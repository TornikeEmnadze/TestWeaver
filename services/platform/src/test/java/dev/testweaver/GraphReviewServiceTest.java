package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class GraphReviewServiceTest {
    final ObjectMapper json=new ObjectMapper();
    final JdbcTemplate db=mock(JdbcTemplate.class);
    final FoundationService graph=mock(FoundationService.class);
    final JobService jobs=mock(JobService.class);
    final GeminiScenarioProvider provider=mock(GeminiScenarioProvider.class);
    final UUID job=UUID.randomUUID();
    GraphReviewService service() throws Exception {
        when(provider.name()).thenReturn("gemini");
        when(provider.available()).thenReturn(true); when(provider.settings()).thenReturn(Map.of("provider","gemini","liveCall",true));
        when(jobs.contextJob("EXTRACTION","p","graph-review")).thenReturn(job);
        when(jobs.feedbackContext("p","graph-review")).thenReturn(json.createArrayNode());
        when(db.queryForList(anyString(),eq("p"),eq("s"))).thenReturn(List.of(Map.of("canonical_json","{\"nodes\":[{\"id\":\"borrow\",\"kind\":\"Operation\"}],\"edges\":[]}","documents","[{\"id\":\"doc\"}]")));
        when(db.queryForList(anyString(),eq("p"))).thenReturn(List.of(Map.of("source_snapshot_id","s")));
        when(graph.source("p","doc")).thenReturn(Map.of("content_sha256","a".repeat(64),"body","Stock decreases.\nStock unchanged."));
        var service=spy(new GraphReviewService(db,json,graph,new GraphReviewBuilder(json),jobs,mock(TransactionTemplate.class),provider,mock(OpenRouterScenarioProvider.class)));
        ObjectNode draft=json.createObjectNode().put("sourceHash","b".repeat(64)).put("reviewer","local-user");
        draft.putNull("expectedActiveSnapshotId"); draft.putArray("nodes"); draft.putArray("edges"); draft.putArray("conflicts");
        doReturn(Map.of("currentSource",true,"review",draft)).when(service).draft("p","s");
        return service;
    }
    ObjectNode output() throws Exception {
        return (ObjectNode)json.readTree("""
          {"nodes":[{"id":"stock","kind":"BusinessRule","statement":"Stock decreases","documentId":"doc","lineStart":1,"lineEnd":1}],
          "edges":[],"conflicts":[]}
          """);
    }
    @Test void flagsMissingReadRulesValueHandoffsAndPersistedEnumValues() throws Exception {
        ObjectNode graph=json.createObjectNode();
        ArrayNode nodes=graph.putArray("nodes"), edges=graph.putArray("edges");
        String contract="""
            {"parameters":[{"in":"path","name":"itemId"}],"responses":{"200":{"schema":{"properties":{"status":{"enum":["CLOSED"]}}}}}}
            """;
        for (String id : List.of("readItem","closeItem"))
            nodes.addObject().put("id",id).put("kind","Operation").put("contractJson",contract);
        var rule=nodes.addObject().put("id","repeat").put("kind","BusinessRule")
                .put("statement","409 ALREADY_CLOSED").put("evidence","409 ALREADY_CLOSED. Stored status stays CLOSED.");
        edges.addObject().put("type","APPLIES_TO").put("from","repeat").put("to","closeItem");
        var notes=ExtractionCoverage.notes(graph,json);
        assertEquals(4,notes.size());
        assertTrue(notes.stream().anyMatch(n -> n.startsWith("readItem has no linked business rule")));
        assertTrue(notes.stream().anyMatch(n -> n.contains("source mentions CLOSED")));
        edges.addObject().put("type","PRODUCES").put("from","createItem").put("to","itemId");
        for (String id : List.of("readItem","closeItem")) {
            edges.addObject().put("type","CONSUMES").put("from",id).put("to","itemId");
            edges.addObject().put("type","REQUIRES").put("from",id).put("to","createItem");
        }
        var readRule=nodes.addObject().put("id","still-readable").put("kind","BusinessRule").put("statement","Read returns 200.")
                .put("evidence","Read returns 200. Closed items remain readable.");
        edges.addObject().put("type","APPLIES_TO").put("from","still-readable").put("to","readItem");
        nodes.addObject().put("id","stored-state").put("kind","BusinessRule").put("statement","Stored status stays CLOSED.")
                .put("documentId","rules").put("sourceLocation","L5-L5");
        rule.put("documentId","rules").put("sourceLocation","L5-L5");
        edges.addObject().put("type","APPLIES_TO").put("from","stored-state").put("to","closeItem");
        edges.addObject().put("type","VERIFIED_BY").put("from","stored-state").put("to","state");
        var remaining=ExtractionCoverage.notes(graph,json);
        assertEquals(1,remaining.size());
        assertTrue(remaining.getFirst().contains("Closed items remain readable."));
        readRule.put("statement",readRule.path("evidence").asText());
        assertTrue(ExtractionCoverage.notes(graph,json).isEmpty());
    }
    @Test void keepsInvalidCandidateEditableWithoutApprovingOrProjectingIt() throws Exception {
        var service=service(); var output=output();
        output.withArray("edges").addObject().put("id","bad").put("type","VERIFIED_BY").put("from","stock").put("to","missing")
                .put("statement","Unknown mapping").put("documentId","doc").put("lineStart",1).put("lineEnd",1);
        when(provider.generateJson(any(),anyString(),anyString(),eq(12000))).thenReturn(new ScenarioProvider.Result(output,json.createObjectNode()));
        var result=service.extract("p","s");
        assertEquals("ERROR",result.get("status")); assertFalse(((JsonNode)result.get("review")).path("conflicts").isEmpty());
        verify(jobs).artifact(eq(job),eq("provider-output.json"),eq("application/json"),any());
        verify(jobs).artifact(eq(job),eq("candidate-review.json"),eq("application/json"),any());
        verify(graph,never()).projectStored(anyString(),anyString());
    }
    @Test void surfacesOpposingClaimsAndPreservesSourceLines() throws Exception {
        var service=service(); var output=output(); var first=(ObjectNode)output.path("nodes").get(0);
        first.putObject("claim").put("subject","stock").put("predicate","change").put("condition","borrow").put("value","-1");
        ObjectNode other=first.deepCopy(); other.put("id","opposite").put("lineStart",2).put("lineEnd",2); ((ObjectNode)other.path("claim")).put("value","0");
        output.withArray("nodes").add(other);
        when(provider.generateJson(any(),anyString(),anyString(),eq(12000))).thenReturn(new ScenarioProvider.Result(output,json.createObjectNode()));
        var result=service.extract("p","s");
        var review=(JsonNode)result.get("review"); assertEquals(1,review.path("conflicts").size());
        assertEquals(2,review.at("/nodes/1/lineStart").asInt());
        verify(jobs).finish(eq(job),eq("PASSED"),any());
        verify(graph,never()).projectStored(anyString(),anyString());
    }
}
