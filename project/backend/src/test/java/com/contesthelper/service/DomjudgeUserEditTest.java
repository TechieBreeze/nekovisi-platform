package com.contesthelper.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class DomjudgeUserEditTest {
    @Test void userEditPreservesPasswordRolesAndOtherFields() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> submitted = new AtomicReference<>();
        AtomicReference<String> currentName = new AtomicReference<>("Original");
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath(), body = "jury";
            if (path.equals("/login")) {
                if (exchange.getRequestMethod().equals("POST")) {
                    exchange.getResponseHeaders().set("Location", "/jury");exchange.sendResponseHeaders(302, -1);exchange.close();return;
                }
                body = "<input name=\"_csrf_token\" value=\"token\">";
            } else if (path.equals("/api/v4/users")) {
                body = "[{\"userid\":42,\"team_id\":\"external-team\"}]";
            } else if (path.equals("/api/v4/teams")) {
                body = "[{\"teamid\":7,\"id\":\"external-team\"}]";
            } else if (path.endsWith("/edit")) {
                if (exchange.getRequestMethod().equals("POST")) {
                    submitted.set(URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
                    currentName.set("Updated");exchange.getResponseHeaders().set("Location", "/jury/users/42");exchange.sendResponseHeaders(302, -1);exchange.close();return;
                }
                body = "<form><input name=\"user[name]\" value=\"" + currentName.get() + "\">"
                        + "<input name=\"user[email]\" value=\"a&amp;b@example.com\">"
                        + "<input name=\"user[plainPassword]\" type=\"password\" value=\"never-send-me\">"
                        + "<input type=\"checkbox\" name=\"user[user_roles][]\" value=\"3\" checked>"
                        + "<input type=\"checkbox\" name=\"user[user_roles][]\" value=\"6\" checked>"
                        + "<input type=\"checkbox\" name=\"user[user_roles][]\" value=\"1\">"
                        + "<select name=\"user[team]\"><option value=\"290\" selected>A</option></select>"
                        + "<input name=\"user[_token]\" value=\"token\"></form>";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);exchange.close();
        });
        server.start();
        try {
            var client = new DomjudgeWebClient("http://127.0.0.1:" + server.getAddress().getPort(), "fixture", "fixture");
            assertEquals(true, client.updateUserPresentation(42, "Updated", 7).get("ok"));
            String body = submitted.get();assertNotNull(body);
            assertFalse(body.contains("never-send-me"));assertFalse(body.contains("user[user_roles][]=1"));
            assertTrue(body.contains("user[user_roles][]=3"));assertTrue(body.contains("user[user_roles][]=6"));
            assertTrue(body.contains("user[email]=a&b@example.com"));assertTrue(body.contains("user[name]=Updated"));
            assertTrue(body.contains("user[team]=290"));
        } finally { server.stop(0); }
    }
}
