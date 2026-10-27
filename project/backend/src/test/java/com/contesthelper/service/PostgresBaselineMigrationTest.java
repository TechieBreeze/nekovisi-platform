package com.contesthelper.service;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Opt in with a dedicated PostgreSQL URL; every test owns a fresh generated database. */
@EnabledIfSystemProperty(named = "lifecycle.pg.url", matches = "jdbc:postgresql:.*")
class PostgresBaselineMigrationTest {
    @TempDir Path legacyDirectory;
    String url = System.getProperty("lifecycle.pg.url");
    String user = System.getProperty("lifecycle.pg.user", "lifecycle");
    String password = System.getProperty("lifecycle.pg.password", "lifecycle-local-only");

    Flyway migrations(String schema, String target) {
        var config = Flyway.configure().dataSource(databaseUrl(schema), user, password)
                .locations("classpath:db/migration").baselineOnMigrate(true).baselineVersion("0");
        if (target != null) config.target(target);
        return config.load();
    }

    String databaseUrl(String database) { return url.substring(0, url.lastIndexOf('/') + 1) + database; }

    String newDatabase() throws SQLException {
        String database = "nvlc_migration_" + UUID.randomUUID().toString().replace("-", "");
        try (var c = DriverManager.getConnection(url, user, password);var s = c.createStatement()) {
            s.execute("CREATE DATABASE " + database);
        }
        return database;
    }

    Connection connection(String database) throws SQLException {
        return DriverManager.getConnection(databaseUrl(database), user, password);
    }

    long count(Connection c, String sql) throws SQLException {
        try (var statement = c.createStatement();var rows = statement.executeQuery(sql)) {
            assertTrue(rows.next());return rows.getLong(1);
        }
    }

    void removeOwnedDatabase(String schema) throws SQLException {
        assertTrue(schema.matches("nvlc_migration_[a-f0-9]{32}"));
        try (var c = DriverManager.getConnection(url, user, password);var s = c.createStatement()) {
            s.execute("DROP DATABASE IF EXISTS " + schema + " WITH (FORCE)");
        }
    }

    @Test void freshDatabaseUsesBaselineAndAllLaterMigrations() throws Exception {
        String schema = newDatabase();
        try {
            migrations(schema, null).migrate();
            try (var c = connection(schema)) {
                assertEquals(1, count(c, "SELECT count(*) FROM flyway_schema_history WHERE version='1' AND type='SQL_BASELINE'"));
                assertEquals(1, count(c, "SELECT count(*) FROM flyway_schema_history WHERE version='10' AND success"));
                assertEquals(3, count(c, "SELECT count(*) FROM information_schema.columns WHERE table_schema=current_schema() AND table_name='seats' AND column_name IN ('x','y','seat_no')"));
                assertEquals(2, count(c, "SELECT count(*) FROM pg_indexes WHERE schemaname=current_schema() AND indexname IN ('uq_contest_registration_account_type','uq_contest_oj_prefix')"));
            }
            migrations(schema, null).validate();
        } finally { removeOwnedDatabase(schema); }
    }

    @Test void v9UpgradePreservesAccountsAndRejectsDuplicatesWithoutDiscardingThem() throws Exception {
        String schema = newDatabase();
        try {
            // Historical deployments created business tables before Flyway was introduced.
            try (var c = connection(schema);var s = c.createStatement();
                 var legacyDdl = getClass().getResourceAsStream("/db/migration/B1__initial_business_schema.sql")) {
                assertNotNull(legacyDdl);
                s.execute(new String(legacyDdl.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            try (var files = Files.list(Path.of("src/main/resources/db/migration"))) {
                for (Path file : files.filter(p -> p.getFileName().toString().matches("V[1-9]__.*\\.sql")).toList()) {
                    Files.copy(file, legacyDirectory.resolve(file.getFileName()));
                }
            }
            Flyway.configure().dataSource(databaseUrl(schema), user, password)
                    .locations("filesystem:" + legacyDirectory.toAbsolutePath()).baselineOnMigrate(true)
                    .baselineVersion("0").target("9").load().migrate();
            try (var c = connection(schema);var s = c.createStatement()) {
                s.execute("INSERT INTO registration_forms(id,name,fields,source_groups,created_at,updated_at) VALUES (1,'fixture','[]','{}',now(),now())");
                s.execute("INSERT INTO contests(id,name,prefix,status,form_id,password_length,penalty_time,is_public,export_fields,created_at,updated_at) VALUES (1,'fixture','fixture','preparing',1,10,20,true,'[]',now(),now())");
                for (int id : new int[]{1, 2}) {
                    s.execute("INSERT INTO contest_accounts(id,contest_id,registration_id,account_type,username,password,display_name,push_status,created_at) VALUES (" + id + ",1,1,'contest','fixture" + id + "','same-password','fixture','pending',now())");
                }
                assertThrows(FlywayException.class, () -> migrations(schema, null).migrate());
                assertEquals(2, count(c, "SELECT count(*) FROM contest_accounts"));
                assertEquals(0, count(c, "SELECT count(*) FROM flyway_schema_history WHERE version='10'"));
                s.execute("DELETE FROM contest_accounts WHERE id=2");
            }
            migrations(schema, null).migrate();
            try (var c = connection(schema)) {
                assertEquals(1, count(c, "SELECT count(*) FROM contest_accounts WHERE username='fixture1' AND password='same-password'"));
                assertEquals(1, count(c, "SELECT count(*) FROM flyway_schema_history WHERE version='10' AND success"));
                assertEquals(0, count(c, "SELECT count(*) FROM flyway_schema_history WHERE type='SQL_BASELINE'"));
                assertEquals(1, count(c, "SELECT count(*) FROM flyway_schema_history WHERE version='1' AND type='SQL'"));
            }
        } finally { removeOwnedDatabase(schema); }
    }
}
