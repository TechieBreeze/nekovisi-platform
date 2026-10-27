package com.contesthelper.service;

import com.contesthelper.config.AuthSessionFilter;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** Isolated H2 transactions and HTTP contracts; does not certify PostgreSQL migrations. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:lifecycle;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.flyway.enabled=false", "spring.jpa.hibernate.ddl-auto=create-drop", "contesthelper.test.fixture-cleanup=false"
})
@AutoConfigureMockMvc
class LifecycleDatabaseTest {
    static final Path DATA = tempDirectory();
    static Path tempDirectory() {
        try { return Files.createTempDirectory("nekovisi-lifecycle-test-"); }
        catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("contesthelper.data-dir", () -> DATA.toString());
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired RoomRepository rooms;
    @Autowired SeatRepository seats;
    @Autowired RegistrationRepository registrations;
    @Autowired ContestAccountRepository accounts;
    @Autowired SeatAssignmentRepository assignments;
    @Autowired ContestAccountService accountService;
    @Autowired PushTaskService pushTasks;
    @Autowired ContestExportService exports;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean ContestPushService pushService;
    MockHttpSession session;
    long contestId, formId, roomId;

    @BeforeEach void createFixture() throws Exception {
        session = new MockHttpSession();
        session.setAttribute(AuthSessionFilter.SESSION_USER_ID, 1L);
        session.setAttribute(AuthSessionFilter.SESSION_USER_ROLE, "ADMIN");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        formId = call("POST", "/api/registrations/forms", Map.of("name", "db-" + suffix, "fields",
                List.of(Map.of("key", "name", "label", "姓名", "type", "text", "required", true))), 201).get("id").asLong();
        for (String name : List.of("Alice", "Bob")) call("POST", "/api/registrations/forms/" + formId + "/records",
                Map.of("source", "S", "data", Map.of("name", name)), 201);
        var room = new Room();room.setName("db-room-" + suffix);room.setCreatedAt(LocalDateTime.now());room.setUpdatedAt(LocalDateTime.now());
        roomId = rooms.saveAndFlush(room).getId();
        for (int i = 1; i <= 2; i++) {
            var seat = new Seat();seat.setRoomId(roomId);seat.setX(i);seat.setY(1);seat.setLabel("A" + i);
            seat.setSeatNo(i == 1 ? 42 : 7);seat.setCreatedAt(LocalDateTime.now());seats.saveAndFlush(seat);
        }
        contestId = call("POST", "/api/contests/", Map.of("name", "db-contest-" + suffix, "prefix", "DB" + suffix,
                "form_id", formId, "room_ids", List.of(roomId)), 200).get("id").asLong();
    }

    @Test void accountBeforeSeatingAndPushedAccountsSurviveReassignment() throws Exception {
        call("POST", endpoint("generate-accounts"), Map.of(), 200);
        call("POST", endpoint("assign-seats") + "?mode=sequential", null, 200);
        List<ContestAccount> first = accounts.findByContestId(contestId);
        assertEquals(2, first.size()); // No warmup configured: only contest accounts.
        Map<String, String> passwords = new HashMap<>();
        for (var account : first) { passwords.put(account.getUsername(), account.getPassword());account.setPushStatus("pushed"); }
        accounts.saveAllAndFlush(first);
        Set<Long> old = new HashSet<>(assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList());
        call("POST", endpoint("assign-seats") + "?force=true&mode=sequential", null, 200);
        Set<Long> current = new HashSet<>(assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList());
        assertTrue(Collections.disjoint(old, current));
        for (var account : accounts.findByContestId(contestId)) {
            assertTrue(current.contains(account.getSeatAssignmentId()));
            assertEquals(passwords.get(account.getUsername()), account.getPassword());
        }
        var json = call("GET", endpoint("accounts"), null, 200);
        Set<String> labels = new HashSet<>();json.forEach(a -> labels.add(a.get("seat_label").asText()));
        assertEquals(Set.of("7", "42"), labels);
        call("DELETE", endpoint("seat-assignments"), null, 200);
        assertTrue(accounts.findByContestId(contestId).stream().allMatch(a -> a.getSeatAssignmentId() == null));
    }

    @Test void failedReplacementAndForcePlanLeaveExistingStateUntouched() throws Exception {
        call("POST", endpoint("assign-seats"), null, 200);
        call("POST", endpoint("generate-accounts"), null, 200);
        var old = assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList();
        call("POST", "/api/registrations/forms/" + formId + "/import", Map.of("source", "S", "records", List.of(Map.of("name", " "))), 400);
        assertEquals(2, registrations.countByFormId(formId));assertEquals(2, accounts.findByContestId(contestId).size());
        var roomSeats = seats.findByRoomIdOrderByYAscXAsc(roomId);roomSeats.forEach(s -> s.setSeatNo(null));seats.saveAllAndFlush(roomSeats);
        JsonNode result = call("POST", endpoint("assign-seats") + "?force=true", null, 200);
        assertEquals(0, result.get("assigned_count").asInt());
        assertEquals(old, assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList());
        call("PUT", endpoint("rooms"), List.of(), 409);
    }

    @Test void fullLocalLifecycleArchivesRosterAndFreezesMutations() throws Exception {
        call("POST", endpoint("generate-accounts"), null, 200);
        call("POST", endpoint("assign-seats"), null, 200);
        call("PUT", endpoint("status"), Map.of("status", "running"), 200);
        call("PUT", endpoint("status"), Map.of("status", "finished"), 200);
        call("POST", "/api/registrations/forms/" + formId + "/records", Map.of("data", Map.of("name", "Too late")), 400);
        call("PUT", endpoint("status"), Map.of("status", "archived"), 200);
        JsonNode archive = call("GET", endpoint("archive"), null, 200);
        assertEquals(2, archive.get("accounts").size());assertEquals(2, archive.get("seats").size());
        assertTrue(call("GET", "/api/registrations/forms/" + formId, null, 200).get("frozen").asBoolean());
        call("POST", endpoint("generate-accounts"), null, 400);
    }

    @Test void concurrentGenerationIsIdempotent() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var tasks = executor.invokeAll(List.of(() -> accountService.generateContestAccounts(contestId),
                    () -> accountService.generateContestAccounts(contestId)), 10, TimeUnit.SECONDS);
            for (var task : tasks) task.get();
            assertEquals(2, accounts.findByContestId(contestId).size());
        } finally { executor.shutdownNow(); }
    }

    @Test void identityCannotDriftAfterAccountGeneration() throws Exception {
        call("POST", endpoint("generate-accounts"), null, 200);
        call("PUT", "/api/contests/" + contestId, Map.of("prefix", "CHANGED"), 409);
        call("PUT", "/api/registrations/forms/" + formId + "/source-group", Map.of("source", "S", "group", "Other"), 409);
        call("PUT", "/api/registrations/forms/" + formId, Map.of("fields", List.of(Map.of("key", "new", "label", "New", "type", "text", "required", true))), 409);
        assertEquals(2, accounts.findByContestId(contestId).size());
    }

    @Test void legacySeatEndpointCreatesUsableCoordinatesAndNumbers() throws Exception {
        var result = call("PUT", "/api/rooms/" + roomId + "/seats", Map.of("mode", "manual", "labels", List.of("A1", "AA2")), 200);
        assertEquals(27, result.get(1).get("x").asInt());
        assertEquals(2, result.get(1).get("seat_no").asInt());
        call("POST", endpoint("assign-seats"), null, 200);
        assertEquals(2, assignments.findByContestId(contestId).size());
    }

    @Test void assignedSeatsCannotBeRenumberedUntilAssignmentsAreCleared() throws Exception {
        call("POST", endpoint("assign-seats"), null, 200);
        long seat = seats.findByRoomIdOrderByYAscXAsc(roomId).getFirst().getId();
        call("PATCH", "/api/seats/" + seat, Map.of("seat_no", 99), 409);
        call("PUT", endpoint("status"), Map.of("status", "running"), 200);
        call("PUT", endpoint("status"), Map.of("status", "finished"), 200);
        call("DELETE", "/api/rooms/" + roomId + "/seats", null, 409);
        assertEquals(2, assignments.findByContestId(contestId).size());
    }

    @Test void pushReservationBlocksOverlappingPushAndStatusTransition() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(invocation -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            return Map.of("success", 0, "failed", 0, "errors", List.of());
        }).when(pushService).pushContestToDomjudge(org.mockito.ArgumentMatchers.eq(contestId),
                org.mockito.ArgumentMatchers.eq("contest"), org.mockito.ArgumentMatchers.eq(false), org.mockito.ArgumentMatchers.any());
        try {
            assertTrue(pushTasks.startPushTask(contestId, "contest", false));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertFalse(pushTasks.startPushTask(contestId, "all", false));
            call("PUT", endpoint("status"), Map.of("status", "running"), 409);
            call("POST", endpoint("generate-accounts"), null, 409);
            call("POST", endpoint("assign-seats"), null, 409);
            long registrationId = registrations.findByFormIdOrderByIdAsc(formId).getFirst().getId();
            call("PATCH", "/api/registrations/forms/" + formId + "/records/" + registrationId,
                    Map.of("data", Map.of("name", "Changed during push")), 409);
        } finally {
            release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (pushTasks.hasRunningPush(contestId) && System.nanoTime() < deadline) Thread.sleep(10);
            assertFalse(pushTasks.hasRunningPush(contestId));
        }
    }

    @Test void exportsSeparateWarmupCredentialsAndUseSeatNumbers() throws Exception {
        call("PUT", "/api/contests/" + contestId, Map.of("warmup_start_time", "2020-01-01T09:00:00+08:00"), 200);
        call("POST", endpoint("generate-accounts"), null, 200);
        call("POST", endpoint("assign-seats"), null, 200);
        assertEquals(4, accounts.findByContestId(contestId).size());
        for (String type : List.of("contest", "warmup")) {
            var rows = (List<?>) exports.getAssignmentsGroupedByRoom(contestId, null, type).getFirst().get("assignments");
            assertEquals(2, rows.size());
            Set<String> numbers = new HashSet<>();
            for (Object value : rows) {
                Map<?, ?> row = (Map<?, ?>) value;
                assertEquals(type, row.get("account_type"));
                assertEquals("warmup".equals(type), row.get("username").toString().matches(".*-[0-9]+$"));
                numbers.add(row.get("seat_label").toString());
            }
            assertEquals(Set.of("7", "42"), numbers);
        }
    }

    @Test void appendDuringContestPreservesOldIdentitiesAndAssignments() throws Exception {
        call("POST", endpoint("generate-accounts"), null, 200);
        call("POST", endpoint("assign-seats") + "?mode=sequential", null, 200);
        var oldIds = accounts.findByContestId(contestId).stream().map(ContestAccount::getId).toList();
        var oldSeats = assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList();
        call("PUT", endpoint("status"), Map.of("status", "running"), 200);
        var result = call("POST", "/api/registrations/forms/" + formId + "/import",
                Map.of("source", "S", "mode", "append", "records", List.of(Map.of("name", "Late"))), 200);
        assertFalse(result.get("replaced").asBoolean());assertEquals(3, registrations.countByFormId(formId));
        call("POST", "/api/rooms/" + roomId + "/seats/batch-upsert", Map.of("items", List.of(Map.of("x",3,"y",1,"seat_no",99))), 200);
        assertEquals(1, call("POST", endpoint("generate-accounts"), null, 200).get("generated_count").asInt());
        assertEquals(1, call("POST", endpoint("assign-seats"), null, 200).get("assigned_count").asInt());
        assertEquals(0, call("POST", endpoint("generate-accounts"), null, 200).get("generated_count").asInt());
        assertTrue(accounts.findByContestId(contestId).stream().map(ContestAccount::getId).toList().containsAll(oldIds));
        assertTrue(assignments.findByContestId(contestId).stream().map(SeatAssignment::getId).toList().containsAll(oldSeats));
        call("POST", "/api/registrations/forms/" + formId + "/import", Map.of("source", "S", "mode", "replace", "records", List.of(Map.of("name", "Wrong"))), 409);
        assertEquals(3, registrations.countByFormId(formId));
    }

    @Test void runningMetadataEditsKeepCredentialsAndOnlyRemoteFieldsDirtyAccounts() throws Exception {
        call("POST", endpoint("generate-accounts"), null, 200);
        var rows = accounts.findByContestId(contestId);
        for (var row : rows) { row.setPushStatus("pushed");row.setPushedAt(LocalDateTime.now()); }
        accounts.saveAllAndFlush(rows);var original = rows.getFirst();
        call("PUT", endpoint("status"), Map.of("status", "running"), 200);
        String record = "/api/registrations/forms/" + formId + "/records/" + original.getRegistrationId();
        call("PATCH", record, Map.of("data", Map.of("phone", "local only")), 200);
        assertEquals("pushed", accounts.findById(original.getId()).orElseThrow().getPushStatus());
        call("PATCH", record, Map.of("data", Map.of("name", "Corrected")), 200);
        var updated = accounts.findById(original.getId()).orElseThrow();
        assertEquals("pending", updated.getPushStatus());assertEquals("Corrected", updated.getDisplayName());
        assertEquals(original.getUsername(), updated.getUsername());assertEquals(original.getPassword(), updated.getPassword());
        assertNotNull(updated.getPushedAt());
    }

    @Test void lateAdditionDoesNotGenerateHistoricalWarmupAccounts() throws Exception {
        call("PUT", "/api/contests/" + contestId, Map.of("warmup_start_time", "2020-01-01T09:00:00+08:00"), 200);
        call("POST", endpoint("generate-accounts"), null, 200);assertEquals(4, accounts.findByContestId(contestId).size());
        call("PUT", endpoint("status"), Map.of("status", "running"), 200);
        call("POST", "/api/registrations/forms/" + formId + "/records", Map.of("source", "S", "data", Map.of("name", "Late")), 201);
        assertEquals(1, call("POST", endpoint("generate-accounts"), null, 200).get("generated_count").asInt());
        assertEquals(2, accounts.findByContestIdAndAccountType(contestId,"warmup").size());
        assertEquals(3, accounts.findByContestIdAndAccountType(contestId,"contest").size());
    }

    String endpoint(String path) { return "/api/contests/" + contestId + "/" + path; }
    JsonNode call(String method, String path, Object body, int expected) throws Exception {
        var request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path).session(session).contentType("application/json");
        if (body != null) request.content(mapper.writeValueAsString(body));
        var response = mvc.perform(request).andReturn().getResponse();
        String content = response.getContentAsString();
        assertEquals(expected, response.getStatus(), method + " " + path + " -> " + content);
        return content.isBlank() ? mapper.nullNode() : mapper.readTree(content);
    }
}
