package dev.testweaver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.springframework.stereotype.Component;

@Component
class ProjectGenerator {
    static final String VERSION = "library-java-v3";
    static final String ROOT = "src/main/java/dev/testweaver/generated/";
    static final String TEST = "src/test/java/dev/testweaver/generated/tests/LibraryWorkflowTest.java";
    static final String STEPS = ROOT + "steps/LibrarySteps.java";
    static final String CONSTANTS = ROOT + "data/LibraryConstants.java";
    static final String SCENARIO = "src/test/resources/scenario.json";
    static final String FEEDBACK = "src/test/resources/evidence/feedback-context.json";
    static final String GRAPH = "src/test/resources/evidence/graph-context.json";
    static final String MAPPINGS = "src/main/resources/db-checks.json";
    private final ObjectMapper mapper;
    private static final Map<String,String> METHODS = Map.ofEntries(
            Map.entry("member", "createMember"), Map.entry("import", "importBook"),
            Map.entry("vendor-title", "verifyImportedBookTitle"), Map.entry("vendor-id", "verifyImportedBookVendorId"),
            Map.entry("initial-stock", "verifyInitialStock"), Map.entry("borrow", "borrowBook"),
            Map.entry("active-loan", "verifyActiveLoan"), Map.entry("borrowed-stock", "verifyBorrowedStock"),
            Map.entry("retry-borrow", "retryBorrow"), Map.entry("single-loan", "verifySingleLoan"),
            Map.entry("unavailable", "verifyUnavailableBookRejected"), Map.entry("return", "returnBook"),
            Map.entry("returned-loan", "verifyReturnedLoan"), Map.entry("restored-stock", "waitForRestoredStock"),
            Map.entry("repeat-return", "returnBookAgain"), Map.entry("unchanged-stock", "verifyStockUnchanged"),
            Map.entry("unchanged-loan-count", "verifyLoanCountUnchanged"), Map.entry("timeout", "verifyCatalogTimeout"),
            Map.entry("no-partial-book", "verifyNoPartialBook"));

    ProjectGenerator(ObjectMapper mapper) { this.mapper = mapper; }

    Map<String,String> files(JsonNode scenario, JsonNode feedback) throws Exception {
        return files(scenario, feedback, mapper.createArrayNode());
    }

    Map<String,String> files(JsonNode scenario, JsonNode feedback, JsonNode context) throws Exception {
        if (!scenario.path("approval").path("status").asText().equals("APPROVED"))
            throw bad("Scenario requires approval");
        if (ApiContract.uploaded(scenario)) return new ApiProjectGenerator(mapper).files(scenario, feedback, context);
        Map<String,String> files = new LinkedHashMap<>();
        Set<String> dynamic = Set.of(TEST, STEPS, CONSTANTS, SCENARIO, FEEDBACK, GRAPH, MAPPINGS);
        for (JsonNode path : mapper.readTree(SeedSnapshot.resource("templates/project-files.json"))) {
            String name = path.asText();
            if (name.equals(".gitignore")) files.put(name, SeedSnapshot.resource("templates/gitignore.template"));
            else if (!dynamic.contains(name)) files.put(name, SeedSnapshot.resource("templates/project/" + name));
        }
        emit(scenario, files);
        files.put(SCENARIO, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(scenario));
        files.put(MAPPINGS, SeedSnapshot.resource("library/db-checks.json"));
        files.put(FEEDBACK, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(feedback));
        return files;
    }

    private void emit(JsonNode scenario, Map<String,String> files) throws Exception {
        Constants constants = new Constants();
        constants.text("SCENARIO_ID", scenario.path("id").asText());
        constants.text("SCENARIO_NAME", scenario.path("name").asText());
        constants.number("SCENARIO_VERSION", scenario.path("version").asInt());
        constants.text("EPIC", "Library API");
        Map<String,String> methods = new LinkedHashMap<>();
        Set<String> identifiers = new HashSet<>();
        List<String> stepIds = new ArrayList<>();
        int order = 0;
        for (JsonNode step : scenario.path("steps")) {
            String id = step.path("id").asText(), prefix = prefix(id);
            if (methods.containsKey(id) || !identifiers.add(prefix)) throw bad("Duplicate step identifier");
            String method = METHODS.getOrDefault(id, "perform" + pascal(id));
            if (methods.containsValue(method)) throw bad("Conflicting step method");
            methods.put(id, method);
            stepIds.add(constants.text(prefix + "_ID", id));
            constants.text(prefix + "_TYPE", step.path("type").asText());
            constants.text(prefix + "_DESCRIPTION", method.replaceAll("([a-z])([A-Z])", "$1 $2"));
            constants.text(prefix + "_TEST_METHOD", "test" + upper(method));
            constants.number(prefix + "_ORDER", ++order);
            List<String> refs = new ArrayList<>();
            int source = 0;
            for (JsonNode ref : step.path("sourceRefs")) refs.add(constants.text(prefix + "_SOURCE_" + ++source, ref.asText()));
            constants.list(prefix + "_SOURCES", refs);
        }
        if (order == 0 || order > 100) throw bad("Expected 1–100 steps");
        constants.list("STEP_IDS", stepIds);
        StringBuilder test = new StringBuilder("""
                package dev.testweaver.generated.tests;

                import dev.testweaver.generated.runners.BaseTest;
                import io.qameta.allure.Epic;
                import io.qameta.allure.Feature;
                import org.testng.annotations.Test;
                import static dev.testweaver.generated.data.LibraryConstants.*;

                @Epic(EPIC)
                @Feature(SCENARIO_NAME)
                public class LibraryWorkflowTest extends BaseTest {
                """);
        StringBuilder methodsCode = new StringBuilder();
        StringBuilder fields = new StringBuilder();
        Map<String,String> variables = new HashMap<>();
        for (JsonNode variable : scenario.path("variables")) {
            if (variable.has("initial")) variables.put(variable.path("name").asText(),
                    expression(variable.path("initial"), variables, constants, "INITIAL_" + prefix(variable.path("name").asText())));
        }
        Set<String> prior = new HashSet<>();
        for (JsonNode step : scenario.path("steps")) {
            String id = step.path("id").asText(), name = methods.get(id), prefix = prefix(id);
            List<String> dependencies = new ArrayList<>();
            for (JsonNode dependency : step.path("dependsOn")) {
                if (!prior.contains(dependency.asText())) throw bad("Dependency must precede its consumer");
                dependencies.add(prefix(dependency.asText()) + "_TEST_METHOD");
            }
            test.append("\n    @Test(priority = ").append(prefix).append("_ORDER, description = ").append(prefix).append("_DESCRIPTION");
            if (!dependencies.isEmpty()) test.append(",\n            dependsOnMethods = {").append(String.join(", ", dependencies)).append("}");
            test.append(")\n    public void test").append(upper(name)).append("() throws Exception {\n        librarySteps.")
                    .append(name).append("();\n    }\n");
            methodsCode.append("\n    @Step(").append(prefix).append("_DESCRIPTION)\n    public LibrarySteps ").append(name)
                    .append("() throws Exception {\n        report.step(").append(prefix).append("_ID, ").append(prefix)
                    .append("_TYPE, ").append(prefix).append("_SOURCES, () -> {\n");
            switch (step.path("type").asText()) {
                case "http" -> emitHttp(methodsCode, fields, step, variables, constants, prefix);
                case "db-check", "poll" -> {
                    boolean poll = step.path("type").asText().equals("poll");
                    if (poll) methodsCode.append("            Polling.untilAsserted(() -> {\n");
                    emitDatabase(methodsCode, step.path("check"), variables, constants, prefix, poll ? "                " : "            ");
                    if (poll) methodsCode.append("            }, ").append(constants.number(prefix + "_INTERVAL_MS", positive(step, "intervalMs")))
                            .append(", ").append(constants.number(prefix + "_TIMEOUT_MS", positive(step, "timeoutMs")))
                            .append(", ").append(constants.number(prefix + "_MAX_ATTEMPTS", positive(step, "maxAttempts")))
                            .append(", report::attempt);\n");
                }
                default -> throw bad("Unsupported step type");
            }
            methodsCode.append("            return null;\n        });\n        return this;\n    }\n");
            prior.add(id);
        }
        files.put(TEST, test.append("}\n").toString());
        files.put(STEPS, """
                package dev.testweaver.generated.steps;

                import dev.testweaver.generated.config.TestConfig;
                import dev.testweaver.generated.data.models.requests.*;
                import dev.testweaver.generated.data.models.responses.*;
                import dev.testweaver.generated.utils.Polling;
                import io.qameta.allure.Step;
                import java.util.Map;
                import static dev.testweaver.generated.data.ApiConstants.*;
                import static dev.testweaver.generated.data.LibraryConstants.*;

                public final class LibrarySteps extends BaseSteps {
                """ + fields + """

                    public LibrarySteps(TestConfig config) throws Exception {
                        super(config);
                        report.scenario(SCENARIO_ID, SCENARIO_VERSION, STEP_IDS);
                    }
                """ + methodsCode + "}\n");
        files.put(CONSTANTS, constants.source());
    }

    private void emitHttp(StringBuilder code, StringBuilder fieldsCode, JsonNode step, Map<String,String> variables,
                          Constants constants, String prefix) throws Exception {
        String op = step.path("operationId").asText();
        int status = step.path("expectedStatus").asInt();
        boolean error = status >= 400 && status <= 599;
        String expected = constants.number(prefix + "_EXPECTED_STATUS", status);
        JsonNode body = step.path("body"), params = step.path("parameters");
        String model, request, call, operation;
        Set<String> fields;
        switch (op) {
            case "createMember" -> {
                only(body, "name"); only(params);
                if (status != 201) throw bad("createMember expects HTTP 201");
                request = "CreateMemberRequest.builder().name(" + expression(body.path("name"), variables, constants, prefix + "_NAME") + ").build()";
                model = "MemberResponse"; call = "api.createMember(request)"; operation = "CREATE_MEMBER_OPERATION";
                fields = Set.of("id", "name");
            }
            case "importBook" -> {
                only(body, "isbn"); only(params);
                if (status != 200 && !error) throw bad("Unsupported import status");
                request = "ImportBookRequest.builder().isbn(" + expression(body.path("isbn"), variables, constants, prefix + "_ISBN") + ").build()";
                model = error ? "ErrorResponse" : "BookResponse"; call = "api.importBook(request)"; operation = "IMPORT_BOOK_OPERATION";
                fields = error ? Set.of("code") : Set.of("id", "isbn", "title", "vendorId", "totalCopies", "availableCopies");
            }
            case "borrowBook" -> {
                only(body, "memberId", "bookId"); only(params, "idempotencyKey");
                if (status != 200 && !error) throw bad("Unsupported borrow status");
                request = "BorrowBookRequest.builder().memberId(" + expression(body.path("memberId"), variables, constants, prefix + "_MEMBER_ID")
                        + ").bookId(" + expression(body.path("bookId"), variables, constants, prefix + "_BOOK_ID") + ").build()";
                call = "api.borrowBook(request, " + expression(params.path("idempotencyKey"), variables, constants, prefix + "_IDEMPOTENCY_KEY") + ")";
                model = error ? "ErrorResponse" : "LoanResponse"; operation = "BORROW_BOOK_OPERATION";
                fields = error ? Set.of("code") : Set.of("id", "memberId", "bookId", "status");
            }
            case "returnLoan" -> {
                only(body); only(params, "loanId");
                if (status != 200) throw bad("returnLoan expects HTTP 200");
                String loan = expression(params.path("loanId"), variables, constants, prefix + "_LOAN_ID");
                request = "Map.of(LOAN_ID_PARAMETER, " + loan + ")";
                model = "LoanResponse"; call = "api.returnLoan(" + loan + ")"; operation = "RETURN_LOAN_OPERATION";
                fields = Set.of("id", "memberId", "bookId", "status");
            }
            default -> throw bad("Unsupported operation: " + op);
        }
        code.append("            var request = ").append(request).append(";\n")
                .append("            ").append(model).append(" response = verifyResponse(").append(operation)
                .append(", request, ").append(call).append(", ").append(expected).append(", ").append(model).append(".class);\n");
        for (JsonNode extraction : step.path("extract")) {
            String variable = extraction.path("variable").asText();
            String field = field(extraction.path("path").asText(), fields);
            if (!extraction.path("valueType").asText().equals("string") || Set.of("totalCopies", "availableCopies").contains(field))
                throw bad("Only string response extraction is supported");
            if (!variable.matches("[A-Za-z][A-Za-z0-9_]*") || javax.lang.model.SourceVersion.isKeyword(variable)
                    || variables.containsKey(variable) || Set.of("report", "api", "database", "request", "response", "stored").contains(variable))
                throw bad("Invalid or duplicate extracted variable");
            fieldsCode.append("    private String ").append(variable).append(";\n");
            code.append("            verifyPresent(").append(constants.text(prefix + "_" + prefix(variable) + "_REQUIRED", "Missing extracted value: " + variable))
                    .append(", response.get").append(upper(field)).append("());\n")
                    .append("            ").append(variable).append(" = response.get").append(upper(field)).append("();\n");
            variables.put(variable, variable);
        }
        int index = 0;
        for (JsonNode assertion : step.path("assertions")) emitAssertion(code, assertion, "response", fields, variables, constants,
                prefix + "_ASSERTION_" + ++index, "            ");
    }

    private void emitDatabase(StringBuilder code, JsonNode check, Map<String,String> variables, Constants constants,
                              String prefix, String indent) throws Exception {
        String method, parameter;
        Set<String> fields;
        switch (check.path("queryId").asText()) {
            case "book-by-id" -> { method = "findBook"; parameter = "bookId"; fields = Set.of("title", "vendorId", "totalCopies", "availableCopies"); }
            case "loan-by-id" -> { method = "findLoan"; parameter = "loanId"; fields = Set.of("status"); }
            case "loan-count-by-book" -> { method = "countLoansForBook"; parameter = "bookId"; fields = Set.of("count"); }
            case "book-count-by-isbn" -> { method = "countBooksByIsbn"; parameter = "isbn"; fields = Set.of("count"); }
            default -> throw bad("Unknown approved DB mapping");
        }
        only(check.path("parameters"), parameter);
        code.append(indent).append("var stored = database.").append(method).append("(")
                .append(expression(check.path("parameters").path(parameter), variables, constants, prefix + "_" + prefix(parameter))).append(");\n");
        emitAssertion(code, check.path("assertion"), "stored", fields, variables, constants, prefix, indent);
    }

    private void emitAssertion(StringBuilder code, JsonNode assertion, String object, Set<String> fields,
                               Map<String,String> variables, Constants constants, String prefix, String indent) throws Exception {
        if (!assertion.path("operator").asText().equals("equals")) throw bad("This generator supports equals assertions only");
        String path = assertion.path("path").asText();
        code.append(indent).append("verifyValue(").append(constants.text(prefix + "_PATH", path)).append(", ")
                .append(expression(assertion.path("expected"), variables, constants, prefix + "_EXPECTED")).append(", ")
                .append(object).append(".get").append(upper(field(path, fields))).append("());\n");
    }

    private String expression(JsonNode binding, Map<String,String> variables, Constants constants, String name) throws Exception {
        if (binding.has("literal")) {
            JsonNode value = binding.get("literal");
            if (value.isTextual()) return constants.text(name, value.asText());
            if (value.isIntegralNumber() && value.canConvertToLong() && Math.abs(value.asDouble()) <= 9007199254740991D)
                return constants.add(name, "long", value.asText() + "L");
            if (value.isBoolean()) return constants.add(name, "boolean", value.asText());
            if (value.isNull()) return constants.add(name, "Object", "null");
            throw bad("Unsupported literal type");
        }
        if (binding.has("fromVariable") && variables.containsKey(binding.path("fromVariable").asText()))
            return variables.get(binding.path("fromVariable").asText());
        throw bad("Unresolved or unsupported binding");
    }

    private class Constants {
        private final Map<String,String> declarations = new LinkedHashMap<>();
        String add(String name, String type, String value) {
            String declaration = "    public static final " + type + " " + name + " = " + value + ";\n";
            String existing = declarations.putIfAbsent(name, declaration);
            if (existing != null && !existing.equals(declaration)) throw bad("Conflicting constant: " + name);
            return name;
        }
        String text(String name, String value) throws Exception { return add(name, "String", mapper.writeValueAsString(value)); }
        String number(String name, int value) { return add(name, "int", Integer.toString(value)); }
        String list(String name, List<String> values) { return add(name, "List<String>", "List.of(" + String.join(", ", values) + ")"); }
        String source() {
            return "package dev.testweaver.generated.data;\n\nimport java.util.List;\n\npublic final class LibraryConstants {\n"
                    + "    private LibraryConstants() {}\n\n" + String.join("", declarations.values()) + "}\n";
        }
    }

    private String field(String path, Set<String> fields) {
        if (!path.startsWith("$.") || !fields.contains(path.substring(2))) throw bad("Unsupported model field: " + path);
        return path.substring(2);
    }
    private void only(JsonNode object, String... names) {
        Set<String> actual = new HashSet<>(); object.fieldNames().forEachRemaining(actual::add);
        if (!object.isObject() || !actual.equals(Set.of(names))) throw bad("Unsupported or missing request fields");
    }
    private int positive(JsonNode step, String field) {
        JsonNode value = step.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 1 || value.asInt() > 60000) throw bad("Invalid polling limit");
        return value.asInt();
    }
    private String prefix(String id) {
        if (!id.matches("[A-Za-z][A-Za-z0-9_-]*")) throw bad("Invalid step identifier");
        return id.replaceAll("([a-z])([A-Z])", "$1_$2").replace('-', '_').toUpperCase(Locale.ROOT);
    }
    private String pascal(String id) { return Arrays.stream(id.split("[-_]")).map(this::upper).reduce("", String::concat); }
    private String upper(String text) { return Character.toUpperCase(text.charAt(0)) + text.substring(1); }
    private IllegalArgumentException bad(String message) { return new IllegalArgumentException(message); }

    byte[] zip(Map<String,String> files) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var file : files.entrySet()) {
                var entry = new ZipEntry(file.getKey()); entry.setTime(0); zip.putNextEntry(entry);
                zip.write(file.getValue().getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }
    Map<String,String> unzip(byte[] content) throws Exception {
        var files = new LinkedHashMap<String,String>(); int total = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                byte[] bytes = zip.readNBytes(250001); total += bytes.length;
                if (bytes.length > 250000 || total > 5000000 || files.size() >= 64 || entry.isDirectory()
                        || files.put(entry.getName(), new String(bytes, StandardCharsets.UTF_8)) != null)
                    throw new IllegalStateException("Invalid generated archive");
            }
        }
        return files;
    }
}
