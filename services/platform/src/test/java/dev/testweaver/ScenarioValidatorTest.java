package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioValidatorTest {
    final ObjectMapper json=new ObjectMapper();
    ObjectNode scenario() throws Exception { return (ObjectNode)json.readTree(SeedSnapshot.resource("library/library-cycle.json")); }
    @Test void acceptsFixtureAndRejectsExtraProperties() throws Exception {
        var validator=new ScenarioValidator(); var body=scenario(); validator.validate(body);
        body.put("sql","DROP TABLE books"); assertThrows(IllegalArgumentException.class,()->validator.validate(body));
    }
    @Test void rejectsUnresolvedVariablesAndSources() throws Exception {
        var validator=new ScenarioValidator(); var body=scenario();
        ((ObjectNode)body.at("/steps/5/body/memberId")).put("fromVariable","unknown");
        assertThrows(IllegalArgumentException.class,()->validator.validate(body));
        var other=scenario(); ((ArrayNode)other.at("/steps/0/sourceRefs")).add("not-a-source");
        assertThrows(IllegalArgumentException.class,()->validator.validate(other));
    }
    @Test void rejectsInvalidTypesAndForwardDependencies() throws Exception {
        var validator=new ScenarioValidator(); var body=scenario();
        ((ObjectNode)body.at("/steps/0/body/name")).put("literal",123);
        assertThrows(IllegalArgumentException.class,()->validator.validate(body));
        var other=scenario(); ((ArrayNode)other.at("/steps/0/dependsOn")).add("return");
        assertThrows(IllegalArgumentException.class,()->validator.validate(other));
    }
    @Test void detectsModifiedApprovedContent() throws Exception {
        var validator=new ScenarioValidator(); var body=scenario();
        body.putObject("approval").put("status","APPROVED").put("scenarioVersion",1).put("contextSnapshotId","library-v1")
                .put("mappingVersion","library-mappings-v1").put("reviewer","test").put("approvedAt","2026-11-07T00:00:00Z").put("contentSha256",JobService.scenarioHash(body));
        validator.validate(body);
        body.put("name","Changed after approval");
        assertThrows(IllegalArgumentException.class,()->validator.validate(body));
    }
}
