package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FoundationTest {
    @Test void seedContainsResolvableEvidenceAndStableHash() throws Exception {
        var first = SeedSnapshot.load(new ObjectMapper());
        var second = SeedSnapshot.load(new ObjectMapper());
        assertEquals(first.hash(), second.hash());
        assertEquals(6, first.nodes().size()); assertEquals(6, first.edges().size());
        for (var node : first.nodes()) {
            assertTrue(node.get("sourceRefs").toString().contains(first.documentHash()));
            assertFalse(node.get("statement").toString().isBlank());
        }
    }

    @Test void cyclesAndOverlongPathsCannotBecomeCompleteContext() {
        var cycle = Map.<String,Object>of("depth", 2, "nodes", List.of(Map.of("id", "a"), Map.of("id", "b"), Map.of("id", "a")));
        assertThrows(FoundationService.ContextCycle.class, () -> FoundationService.validatePaths(List.of(cycle)));
        var tooDeep = Map.<String,Object>of("depth", 8, "nodes", List.of());
        assertThrows(FoundationService.ContextLimit.class, () -> FoundationService.validatePaths(List.of(tooDeep)));
        assertDoesNotThrow(() -> FoundationService.validatePaths(List.of(Map.of("depth", 1, "nodes", List.of(Map.of("id", "a"), Map.of("id", "b"))))));
    }
}
