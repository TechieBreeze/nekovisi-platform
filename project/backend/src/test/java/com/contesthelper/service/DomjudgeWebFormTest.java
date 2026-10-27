package com.contesthelper.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class DomjudgeWebFormTest {
    @Test void absentPenaltyFieldDoesNotInvalidateDomjudge9Form() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> submitted = new AtomicReference<>();
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = "jury";
            if ("/login".equals(path)) {
                if ("POST".equals(exchange.getRequestMethod())) {
                    exchange.getResponseHeaders().set("Location", "/jury");
                    exchange.sendResponseHeaders(302, -1);exchange.close();return;
                }
                body = "<input name=\"_csrf_token\" value=\"token\">";
            } else if (path.startsWith("/api/v4/contests/")) {
                body = "{\"penalty_time\":20}";
            } else if (path.endsWith("/edit")) {
                if ("POST".equals(exchange.getRequestMethod())) {
                    submitted.set(URLDecoder.decode(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8));
                    exchange.getResponseHeaders().set("Location", "/jury/contests/13");
                    exchange.sendResponseHeaders(302, -1);exchange.close();return;
                }
                body = "<input name=\"contest[name]\" value=\"Fixture\">"
                        + "<input name=\"contest[problems][0][shortname]\" value=\"A\">"
                        + "<select name=\"contest[problems][0][problem]\"><option selected=\"selected\" value=\"55\">A</option></select>"
                        + "<select name=\"contest[languages][]\" multiple><option selected=\"selected\" value=\"c\">C</option></select>"
                        + "<script type=\"text/html\"><input name=\"contest[problems][__name__][shortname]\" value=\"\"></script>"
                        + "<input name=\"contest[public]\" type=\"radio\" checked value=\"1\">"
                        + "<input name=\"contest[_token]\" value=\"token\">";
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
        });
        server.start();
        try {
            var client = new DomjudgeWebClient("http://127.0.0.1:" + server.getAddress().getPort(), "fixture", "fixture");
            assertEquals(true, client.updateContestSettings(13, Map.of("penaltyTime", 20, "public", true)).get("ok"));
            assertNotNull(submitted.get());
            assertFalse(submitted.get().contains("contest[penaltyTime]"));
            assertTrue(submitted.get().contains("contest[public]=1"));
            assertTrue(submitted.get().contains("contest[problems][0][shortname]=A"));
            assertTrue(submitted.get().contains("contest[problems][0][problem]=55"));
            assertTrue(submitted.get().contains("contest[languages][]=c"));
            assertFalse(submitted.get().contains("__name__"));
            String acceptedBody = submitted.get();
            assertEquals(false, client.updateContestSettings(13, Map.of("penaltyTime", 30)).get("ok"));
            assertEquals(acceptedBody, submitted.get(), "Unsupported global penalty must not submit the edit form");
        } finally { server.stop(0); }
    }
}
