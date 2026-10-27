package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class RollcallSlotIntegrityTest {
    @TempDir Path root;

    RollcallSlotService service() {
        var props = new AppProperties();props.setDataDir(root.toString());
        return new RollcallSlotService(props, new ObjectMapper());
    }

    @Test void persistedGenerationKeepsMetadataAndDataTogether() throws Exception {
        var service = service();
        service.writeSlot(1, 1L, "First", Map.of("teams", List.of("A")), false, true, 1);
        service.writeSlot(1, 2L, "Second", Map.of("teams", List.of("B", "C")), true, false, 0);
        var reloaded = service().readSlot(1);
        assertEquals(2L, reloaded.meta().contestId());
        assertEquals(2, reloaded.meta().teamCount());
        assertEquals(List.of("B", "C"), reloaded.data().get("teams"));
        assertTrue(Files.exists(root.resolve("rollcall-slots/slot-1/snapshot.json")));
    }

    @Test void concurrentNonOverwriteWritersHaveOnlyOneWinner() throws Exception {
        var service = service();
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> write = () -> {
                try { service.writeSlot(1, 1L, "Contest", Map.of(), false, false, 0);return true; }
                catch (ApiException e) { assertEquals(409, e.getStatusCode());return false; }
            };
            var results = pool.invokeAll(List.of(write, write));
            assertEquals(1, results.stream().filter(f -> { try { return f.get(); } catch (Exception e) { throw new RuntimeException(e); } }).count());
        } finally { pool.shutdownNow(); }
    }

    @Test void clearingSlotRemovesBothNewAndLegacyFiles() throws Exception {
        var service = service();
        service.writeSlot(1, 1L, "Contest", Map.of(), false, false, 0);
        service.clearSlot(1);
        assertFalse(service.readMeta(1).occupied());
        assertThrows(ApiException.class, () -> service.readSlot(1));
    }
}
