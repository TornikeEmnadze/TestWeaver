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
