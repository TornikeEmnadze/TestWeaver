package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GraphReviewBuilderTest {
    final ObjectMapper json=new ObjectMapper();
    final GraphReviewBuilder builder=new GraphReviewBuilder(json);
    final Map<String,GraphReviewBuilder.Source> sources=Map.of("rules",new GraphReviewBuilder.Source("rules","a".repeat(64),"Borrow requires import.\nStock decreases."));
    JsonNode parsed() throws Exception { return json.readTree("""
        {"nodes":[{"id":"borrow","kind":"Operation","projectId":"books"},{"id":"import","kind":"Operation","projectId":"books"},{"id":"rules","kind":"SourceDocumentVersion","projectId":"books"}],"edges":[]}
        """); }
    ObjectNode review() throws Exception { return (ObjectNode)json.readTree("""
        {"nodes":[{"id":"stock","kind":"BusinessRule","statement":"Stock decreases","documentId":"rules","lineStart":2,"lineEnd":2}],
        "edges":[{"id":"borrow-import","from":"borrow","to":"import","type":"REQUIRES","statement":"Borrow requires import","documentId":"rules","lineStart":1,"lineEnd":1}],"conflicts":[]}
        """); }
    @Test void bindsApprovedFactsToExactSourceAndSnapshot() throws Exception {
        var result=builder.build("books","review-1",parsed(),review(),sources);
        assertEquals(4,result.path("nodes").size()); assertEquals(2,result.path("edges").size());
        var rule=result.path("nodes").get(3);
        assertEquals("Stock decreases.",rule.path("evidence").asText());
        assertEquals("review-1",rule.path("snapshotId").asText()); assertEquals("APPROVED",rule.path("reviewStatus").asText());
    }
    @Test void rejectsCyclesUnresolvedEndpointsAndInvalidKinds() throws Exception {
        var cycle=review(); ObjectNode edge=cycle.path("edges").get(0).deepCopy();
        edge.put("id","reverse").put("from","import").put("to","borrow"); ((ArrayNode)cycle.path("edges")).add(edge);
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),cycle,sources));
        var unresolved=review(); ((ObjectNode)unresolved.path("edges").get(0)).put("to","missing");
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),unresolved,sources));
        var invalid=review(); ((ObjectNode)invalid.path("nodes").get(0)).put("kind","Operation");
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),invalid,sources));
    }
    @Test void rejectsFabricatedEvidenceUnknownMappingsAndConflicts() throws Exception {
        var invalid=review(); ((ObjectNode)invalid.path("nodes").get(0)).put("lineEnd",999);
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),invalid,sources));
        var mapping=review(); ((ObjectNode)mapping.path("nodes").get(0)).put("kind","DbCheck");
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),mapping,sources));
        var conflict=review(); ((ArrayNode)conflict.path("conflicts")).add("Two sources disagree");
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),conflict,sources));
    }
    @Test void clearingConflictListDoesNotApproveContradictoryClaims() throws Exception {
        var review=review();
        var first=(ObjectNode)review.path("nodes").get(0);
        first.putObject("claim").put("subject","stock").put("predicate","change").put("condition","borrow").put("value","-1");
        ObjectNode second=first.deepCopy(); second.put("id","opposing"); ((ObjectNode)second.path("claim")).put("value","0");
        ((ArrayNode)review.path("nodes")).add(second);
        assertThrows(IllegalArgumentException.class,()->builder.build("books","review-1",parsed(),review,sources));
        assertDoesNotThrow(()->builder.build("books","candidate",parsed(),review,sources,true));
    }
}
