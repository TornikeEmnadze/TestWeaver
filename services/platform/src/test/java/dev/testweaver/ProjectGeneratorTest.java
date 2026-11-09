package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProjectGeneratorTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void approvalHashIgnoresObjectKeyOrderButDetectsStepEdits() throws Exception {
        var a = json.readTree("{\"id\":\"s1\",\"version\":1,\"approval\":{\"status\":\"DRAFT\"}}");
        var b = json.readTree("{\"approval\":{\"status\":\"APPROVED\"},\"version\":1,\"id\":\"s1\"}");
        assertEquals(JobService.scenarioHash(a), JobService.scenarioHash(b));
        ((ObjectNode) b).put("version", 2);
        assertNotEquals(JobService.scenarioHash(a), JobService.scenarioHash(b));
    }

    @Test void exportRequiresApprovalAndRoundTripsTheExactInputs() throws Exception {
        ObjectNode scenario = (ObjectNode) json.readTree(SeedSnapshot.resource("library/library-cycle.json"));
        var generator = new ProjectGenerator(json);
        assertThrows(IllegalArgumentException.class, () -> generator.files(scenario, json.createArrayNode()));
        scenario.putObject("approval").put("status", "APPROVED");
        var files = generator.files(scenario, json.createArrayNode());
        assertEquals(files, generator.unzip(generator.zip(files)));
        String test = files.get(ProjectGenerator.TEST);
        assertTrue(test.contains("librarySteps.createMember();"));
        assertTrue(test.contains("org.testng.annotations.Test"));
        assertTrue(test.contains("dependsOnMethods = {ACTIVE_LOAN_TEST_METHOD}"));
        assertFalse(test.contains("\""), "Test classes must not contain string literals");
        assertFalse(test.contains("report."));
        assertFalse(test.contains("assertValue"));
        assertFalse(test.contains("Response"));
        String steps = files.get(ProjectGenerator.STEPS);
        assertTrue(steps.contains("BorrowBookRequest.builder().memberId(memberId).bookId(bookId)"));
        assertTrue(steps.contains("verifyValue(BORROWED_STOCK_PATH, BORROWED_STOCK_EXPECTED, stored.getAvailableCopies())"));
        assertTrue(steps.contains("Polling.untilAsserted"));
        assertFalse(steps.contains("\""), "Generated steps use constants for their literals");
        assertFalse(test.contains("runStep("));
        assertFalse(files.get(ProjectGenerator.SCENARIO).contains("DB_PASSWORD="));
        assertTrue(files.containsKey("src/main/java/dev/testweaver/generated/api/client/LibraryApiClient.java"));
        assertTrue(files.containsKey("src/main/resources/test.properties"));
    }

    @Test void emittedJavaTracksApprovedAssertionsAndEscapesStringLiterals() throws Exception {
        ObjectNode scenario = (ObjectNode) json.readTree(SeedSnapshot.resource("library/library-cycle.json"));
        scenario.putObject("approval").put("status", "APPROVED");
        ((ObjectNode) scenario.at("/steps/0/body/name")).put("literal", "Reader \"quoted\"\nsecond line");
        ((ObjectNode) scenario.at("/steps/7/check/assertion/expected")).put("literal", 42);
        String source = new ProjectGenerator(json).files(scenario, json.createArrayNode()).get(ProjectGenerator.CONSTANTS);
        assertTrue(source.contains("Reader \\\"quoted\\\"\\nsecond line"));
        assertTrue(source.contains("BORROWED_STOCK_EXPECTED = 42L"));
    }

    @Test void unknownFieldsAndBindingsFailInsteadOfDroppingAssertions() throws Exception {
        ObjectNode scenario = (ObjectNode) json.readTree(SeedSnapshot.resource("library/library-cycle.json"));
        scenario.putObject("approval").put("status", "APPROVED");
        ((ObjectNode) scenario.at("/steps/7/check/assertion")).put("path", "$.unknownField");
        assertThrows(IllegalArgumentException.class,
                () -> new ProjectGenerator(json).files(scenario, json.createArrayNode()));
        ((ObjectNode) scenario.at("/steps/7/check/assertion")).put("path", "$.availableCopies");
        ((ObjectNode) scenario.at("/steps/5/body/memberId")).put("fromVariable", "notProduced");
        assertThrows(IllegalArgumentException.class,
                () -> new ProjectGenerator(json).files(scenario, json.createArrayNode()));
    }
}
