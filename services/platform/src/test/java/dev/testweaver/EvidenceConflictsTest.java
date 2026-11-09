package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class EvidenceConflictsTest {
    final ObjectMapper json=new ObjectMapper();
    ObjectNode rule(String id,String condition,String value) {
        ObjectNode node=json.createObjectNode().put("id",id).put("kind","BusinessRule");
        node.putObject("claim").put("subject","available copies").put("predicate","change").put("condition",condition).put("value",value);
        return node;
    }
    @Test void detectsContradictionButKeepsDifferentConditionsSeparate() {
        ObjectNode review=json.createObjectNode();
        ArrayNode nodes=review.putArray("nodes");
        nodes.add(rule("borrow","initial borrow","-1")).add(rule("retry","duplicate borrow","0"));
        assertTrue(EvidenceConflicts.detect(review).isEmpty());
        nodes.add(rule("opposing"," INITIAL  BORROW ","0"));
        assertTrue(EvidenceConflicts.detect(review).getFirst().contains("borrow and opposing"));
    }
    @Test void rejectsMalformedClaimsAndDetectsAmbiguousProducers() {
        ObjectNode review=json.createObjectNode();
        ObjectNode rule=rule("invalid","borrow","-1"); ((ObjectNode)rule.path("claim")).remove("condition");
        review.putArray("nodes").add(rule);
        assertThrows(IllegalArgumentException.class,()->EvidenceConflicts.detect(review));
        review.putArray("nodes");
        var edges=review.putArray("edges");
        edges.addObject().put("type","PRODUCES").put("from","first").put("to","id");
        edges.addObject().put("type","PRODUCES").put("from","second").put("to","id");
        assertTrue(EvidenceConflicts.detect(review).getFirst().contains("Ambiguous producer"));
    }
}
