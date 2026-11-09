package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ScenarioPlanningServiceTest {
    final ObjectMapper json = new ObjectMapper();
    final FoundationService graph = mock(FoundationService.class);
    final JobService jobs = mock(JobService.class);
    final ScenarioProvider provider = mock(ScenarioProvider.class);
    final UUID job = UUID.randomUUID();
    final Map<String,JsonNode> saved = new HashMap<>();

    ScenarioPlanningService setup() throws Exception {
        when(provider.name()).thenReturn("gemini");
        when(provider.available()).thenReturn(true);
        when(provider.settings()).thenReturn(Map.of("provider", "gemini", "liveCall", true, "model", "test-model", "timeoutMs", 90000, "retryCount", 0));
        when(jobs.contextJob("SCENARIO", "books", "vendor-timeout")).thenReturn(job);
        when(jobs.feedbackContext("books", "vendor-timeout")).thenReturn(json.createArrayNode());
        when(graph.retrieve("books", "review-1", "importBook")).thenReturn(Map.of("operationId", "importBook"));
        doAnswer(call -> { saved.put(call.getArgument(1), json.readTree((byte[])call.getArgument(3))); return null; })
                .when(jobs).artifact(eq(job), anyString(), eq("application/json"), any(byte[].class));
        return new ScenarioPlanningService(json, graph, jobs, List.of(provider));
    }

    @Test void retrievalFailureDoesNotClaimAProviderCall() throws Exception {
        var service = setup();
        when(graph.retrieve("books", "review-1", "importBook")).thenThrow(new IllegalStateException("Graph unavailable"));
        assertEquals("ERROR", service.plan("books", "review-1", "vendor-timeout", "gemini").get("status"));
        assertEquals("retrieval", saved.get("generation-error.json").path("stage").asText());
        assertEquals(0, saved.get("generation-error.json").path("providerInvocations").asInt());
        verify(provider, never()).generate(any());
        assertFalse(saved.containsKey("provider-attempt.json"));
    }

    @Test void providerFailureKeepsSettingsWithoutInventingUsage() throws Exception {
        var service = setup();
        when(provider.generate(any())).thenThrow(new IllegalStateException("Request timed out"));
        service.plan("books", "review-1", "vendor-timeout", "gemini");
        assertEquals(90000, saved.get("provider-attempt.json").path("timeoutMs").asInt());
        assertEquals("provider", saved.get("generation-error.json").path("stage").asText());
        assertEquals(1, saved.get("generation-error.json").path("providerInvocations").asInt());
        assertFalse(saved.containsKey("provider.json"));
        verify(provider, times(1)).generate(any());
    }

    @Test void rejectedOutputKeepsProviderEvidenceAndValidationStage() throws Exception {
        var service = setup();
        var metadata = json.createObjectNode().put("provider", "gemini").put("liveCall", true);
        metadata.putObject("usage").put("promptTokenCount", 123);
        when(provider.generate(any())).thenReturn(new ScenarioProvider.Result(json.createObjectNode(), metadata));
        when(jobs.savePlan(eq(job), anyString(), anyString(), anyString(), any(), any(), any())).thenThrow(new IllegalArgumentException("Invalid source"));
        service.plan("books", "review-1", "vendor-timeout", "gemini");
        assertEquals("validation", saved.get("generation-error.json").path("stage").asText());
        assertEquals(123, saved.get("provider.json").at("/usage/promptTokenCount").asInt());
        assertTrue(saved.containsKey("provider-output.json"));
    }
}
