package dev.testweaver.generated.api.client;

import dev.testweaver.generated.config.TestConfig;
import io.restassured.builder.RequestSpecBuilder;
import io.restassured.config.HttpClientConfig;
import io.restassured.config.RedirectConfig;
import io.restassured.config.RestAssuredConfig;
import io.restassured.specification.RequestSpecification;
import io.qameta.allure.restassured.AllureRestAssured;
import static io.restassured.RestAssured.given;
import static dev.testweaver.generated.data.ApiConstants.*;

public abstract class BaseApi {
    private final RequestSpecification specification;

    protected BaseApi(TestConfig config) {
        specification = new RequestSpecBuilder()
                .setBaseUri(config.apiBaseUrl())
                .setContentType(JSON_CONTENT_TYPE)
                .addHeader(RUN_HEADER, config.runId())
                .addFilter(new AllureRestAssured())
                .setConfig(RestAssuredConfig.config()
                        .redirect(RedirectConfig.redirectConfig().followRedirects(false))
                        .httpClient(HttpClientConfig.httpClientConfig()
                                .setParam(CONNECT_TIMEOUT_PARAMETER, CONNECT_TIMEOUT_MS)
                                .setParam(SOCKET_TIMEOUT_PARAMETER, SOCKET_TIMEOUT_MS)))
                .build();
    }

    protected RequestSpecification request() {
        return given().spec(specification);
    }
}
