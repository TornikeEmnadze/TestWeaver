package dev.testweaver.generated.steps;

import dev.testweaver.generated.api.client.LibraryApiClient;
import dev.testweaver.generated.config.TestConfig;
import dev.testweaver.generated.db.LibraryRepository;
import dev.testweaver.generated.reporting.ExecutionReport;
import io.restassured.response.Response;
import java.math.BigDecimal;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

public abstract class BaseSteps {
    protected final LibraryApiClient api;
    protected final LibraryRepository database;
    protected final ExecutionReport report;

    protected BaseSteps(TestConfig config) throws Exception {
        report = new ExecutionReport(config.runId());
        api = new LibraryApiClient(config);
        database = new LibraryRepository(config, report);
    }

    protected <T> T verifyResponse(String operation, Object request, Response response,
                                   int expectedStatus, Class<T> model) throws Exception {
        report.http(operation, request, expectedStatus, response.statusCode(), response.asString());
        return response.then().statusCode(expectedStatus).extract().as(model);
    }

    protected void verifyValue(String path, Object expected, Object actual) {
        report.assertion(path, expected, actual);
        if (expected instanceof Number && actual instanceof Number)
            assertThat(path, new BigDecimal(actual.toString()).stripTrailingZeros(),
                    equalTo(new BigDecimal(expected.toString()).stripTrailingZeros()));
        else assertThat(path, actual, equalTo(expected));
    }

    protected void verifyPresent(String message, Object actual) {
        assertThat(message, actual, notNullValue());
    }

    public void finish() throws Exception { report.save(); }
}
