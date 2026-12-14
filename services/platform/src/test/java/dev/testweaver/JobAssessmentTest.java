package dev.testweaver;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JobAssessmentTest {
    final ObjectMapper json = new ObjectMapper();

    @Test void omissionDependsOnObjective() throws Exception {
        var files = json.readTree("""
                {"scenario.json":{"steps":[{"operationId":"borrowBook"},{"check":{"queryId":"loan-by-id"}}]},
                 "graph-context.json":[{"operationId":"borrowBook","db-checks":[{"nodes":[{},{},{"id":"book-by-id"}]}]}],
                 "planning-input.json":{"objective":"Check loan status"}}
                """);
        assertEquals(4,JobAssessment.check("SCENARIO","PASSED",files,files).rating());
        ((ObjectNode)files.path("planning-input.json")).put("objective","Check loan status and inventory");
        assertEquals(3,JobAssessment.check("SCENARIO","PASSED",files,files).rating());
    }

    @Test void providerFailureIsNotAQualityFailure() throws Exception {
        var files = json.readTree("""
                {"generation-error.json":{"stage":"provider","errorType":"IllegalArgumentException"},"provider-output.json":{}}
                """);
        assertNull(JobAssessment.check("SCENARIO","ERROR",files,files).rating());
        ((ObjectNode) files.get("generation-error.json")).put("stage","validation");
        var score = JobAssessment.check("SCENARIO","ERROR",files,files);
        assertEquals(1,score.rating());
        assertTrue(score.questions().isEmpty());
    }

    @Test void critiqueRequiresACitationAndAnExistingQuestion() throws Exception {
        var input = json.readTree("""
                {"questions":["Which status?"],"evidence":{"graph-context.json":[{"statement":"stores CANCELLED"}]}}
                """);
        var reply = json.readTree("""
                {"findings":[{"question":0,"artifact":"graph-context.json","pointer":"/0/statement",
                "quote":"stores CANCELLED","suggestion":"Check stored status."}]}
                """);
        assertEquals(1,JobAssessment.verifiedFindings(input,reply).size());
        var finding = (ObjectNode)reply.at("/findings/0");
        finding.put("question",1);
        assertThrows(IllegalArgumentException.class,()-> JobAssessment.verifiedFindings(input,reply));
        finding.put("question",0).put("quote","stores ALREADY_CANCELLED");
        assertThrows(IllegalArgumentException.class,()-> JobAssessment.verifiedFindings(input,reply));
    }
}
