package dev.testweaver;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContextGroundingTest {
    final ObjectMapper json=new ObjectMapper();
    @Test void enforcesRetrievedDependenciesAndDatabaseMappings() throws Exception {
        JsonNode context=json.readTree("""
          [{"operationId":"importBook"},{"operationId":"borrowBook","prerequisites":[{"edges":[{"type":"REQUIRES","from":"borrowBook","to":"importBook"}]}],
          "db-checks":[{"nodes":[{"kind":"DbCheck","id":"book-by-id"}]}]}]
          """);
        ObjectNode scenario=json.createObjectNode(); ArrayNode steps=scenario.putArray("steps");
        steps.addObject().put("operationId","borrowBook");
        assertThrows(IllegalArgumentException.class,()->ContextGrounding.validate(scenario,context));
        steps.removeAll(); steps.addObject().put("operationId","importBook"); steps.addObject().put("operationId","borrowBook");
        ObjectNode check=steps.addObject().putObject("check").put("queryId","book-by-id");
        assertDoesNotThrow(()->ContextGrounding.validate(scenario,context));
        check.put("queryId","loan-by-id");
        assertThrows(IllegalArgumentException.class,()->ContextGrounding.validate(scenario,context));
        check.put("queryId","book-by-id");
        steps.addObject().put("operationId","deleteBook");
        assertTrue(assertThrows(IllegalArgumentException.class,()->ContextGrounding.validate(scenario,context))
                .getMessage().contains("Operation is outside retrieved Neo4j context"));
    }
}
