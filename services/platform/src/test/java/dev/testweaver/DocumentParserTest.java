package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DocumentParserTest {
    private final DocumentParser parser = new DocumentParser(new ObjectMapper());
    private static final String API = """
        {"openapi":"3.0.3","info":{"title":"Books","version":"1"},"paths":{
          "/books/{id}":{"get":{"operationId":"getBook","responses":{"200":{"description":"OK"}}}}
        }}
        """;
    private DocumentParser.Document api(String body) { return new DocumentParser.Document("api.json", "OPENAPI", body); }

    @Test void preservesSourcesAndProducesUnreviewedScopedFacts() throws Exception {
        var first = parser.parse("books", List.of(api(API), new DocumentParser.Document("rules.md", "MARKDOWN", "# Rules\r\nBorrow reduces stock.\r\n")));
        var second = parser.parse("books", List.of(api(API)));
        assertNotEquals(first.snapshot().snapshotId(), second.snapshot().snapshotId());
        assertEquals(first.documents().getFirst().id(), second.documents().getFirst().id());
        assertEquals("# Rules\nBorrow reduces stock.\n", first.documents().get(1).body());
        assertEquals(3, first.snapshot().nodes().size());
        assertEquals(1, first.snapshot().edges().size());
        var operation = first.snapshot().nodes().get(1);
        assertEquals("#/paths/~1books~1{id}/get", operation.get("sourceLocation"));
        assertEquals("books", operation.get("projectId"));
        assertEquals("UNREVIEWED", operation.get("reviewStatus"));
        assertEquals(SeedSnapshot.sha256(API), operation.get("sourceSha256"));
        assertTrue(first.warnings().stream().anyMatch(warning -> warning.contains("No AI")));
    }

    @Test void rejectsBadVersionsDuplicateKeysAndOperationIds() {
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(api(API.replace("3.0.3", "2.0")))));
        assertThrows(Exception.class, () -> parser.parse("books", List.of(api(API.replace("\"openapi\":", "\"openapi\":\"3.1.0\",\"openapi\":")))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(api(API), new DocumentParser.Document("other.json", "OPENAPI", API))));
    }

    @Test void onlyAcceptsResolvableLocalReferences() throws Exception {
        String local = API.replace("\"description\":\"OK\"", "\"description\":\"OK\",\"$ref\":\"#/info\"");
        assertEquals(2, parser.parse("books", List.of(api(local))).snapshot().nodes().size());
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(api(local.replace("#/info", "https://example.com/schema")))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(api(local.replace("#/info", "#/missing")))));
    }

    @Test void rejectsInvalidScopeFilenamesAndOversizedInput() {
        assertThrows(IllegalArgumentException.class, () -> parser.parse("library", List.of(api(API))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("bad/scope", List.of(api(API))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(new DocumentParser.Document("../rules.md", "TEXT", "rules"))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(new DocumentParser.Document("rules.md", "TEXT", "x".repeat(1_000_001)))));
        assertThrows(IllegalArgumentException.class, () -> parser.parse("books", List.of(api(API), api(API))));
    }
}
