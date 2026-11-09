package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScenarioPromptTest {
    @Test void includesArchitectureExternalCallsAndTheirSources() throws Exception {
        ObjectMapper json=new ObjectMapper();
        var bundle=json.createObjectNode();
        var path=bundle.putArray("external-calls").addObject();
        path.putArray("nodes").addObject().put("id","catalog").put("kind","ExternalService").put("statement","Calls catalog over HTTP")
                .put("documentId","design").put("sourceSha256","a".repeat(64)).put("sourceLocation","L7-L7");
        path.putArray("edges").addObject().put("id","call").put("type","CALLS").put("from","importBook").put("to","catalog")
                .put("documentId","design").put("sourceSha256","a".repeat(64)).put("sourceLocation","L7-L7");
        var input=ScenarioPrompt.input(json,new ScenarioProvider.Request("books","review-1","library-cycle",json.createArrayNode().add(bundle),json.createArrayNode()));
        assertEquals("ExternalService",input.at("/context/nodes/0/kind").asText());
        assertEquals("CALLS",input.at("/context/edges/0/type").asText());
        assertEquals("design",input.at("/sourceCatalog/0/documentVersionId").asText());
        assertEquals(1,input.path("sourceCatalog").size());
    }
    @Test void deduplicatesRetrievedFactsAndPreservesExactSourceLocators() throws Exception {
        ObjectMapper json = new ObjectMapper();
        var operation = json.createObjectNode().put("id", "importBook").put("kind", "Operation")
                .put("documentId", "api-doc").put("sourceSha256", "a".repeat(64)).put("sourceLocation", "#/paths/~1books~1import/post");
        var rule = json.createObjectNode().put("id", "stock").put("kind", "BusinessRule").put("statement", "One copy")
                .put("documentId", "rules-doc").put("sourceSha256", "b".repeat(64)).put("sourceLocation", "L4-L5");
        var bundle = json.createObjectNode();
        bundle.set("operation", operation);
        bundle.putArray("rules").addObject().putArray("nodes").add(operation).add(rule);
        var context = json.createArrayNode().add(bundle).add(bundle);
        var input = ScenarioPrompt.input(json, new ScenarioProvider.Request("books", "review-1", "library-cycle", context, json.createArrayNode()));
        assertEquals(2, input.at("/context/nodes").size());
        assertEquals(2, input.path("sourceCatalog").size());
        assertEquals("/paths/~1books~1import/post", input.at("/sourceCatalog/0/locator/jsonPointer").asText());
        assertEquals(5, input.at("/sourceCatalog/1/locator/lineEnd").asInt());
        assertEquals("b".repeat(64), input.at("/sourceCatalog/1/contentSha256").asText());
        assertEquals(200, input.at("/executionProfile/successStatus/importBook").asInt());
        assertEquals("9780140328721", input.at("/executionProfile/catalogFixture/isbn").asText());
    }
}
