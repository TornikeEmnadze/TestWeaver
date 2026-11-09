package dev.testweaver.generated.api.client;

import dev.testweaver.generated.config.TestConfig;
import dev.testweaver.generated.data.models.requests.*;
import io.restassured.response.Response;
import static dev.testweaver.generated.data.ApiConstants.*;

public final class LibraryApiClient extends BaseApi {
    public LibraryApiClient(TestConfig config) { super(config); }

    public Response createMember(CreateMemberRequest body) {
        return request().body(body).when().post(MEMBERS_PATH);
    }

    public Response importBook(ImportBookRequest body) {
        return request().body(body).when().post(IMPORT_BOOK_PATH);
    }

    public Response borrowBook(BorrowBookRequest body, String idempotencyKey) {
        return request().header(IDEMPOTENCY_HEADER, idempotencyKey).body(body).when().post(LOANS_PATH);
    }

    public Response returnLoan(String loanId) {
        return request().pathParam(LOAN_ID_PARAMETER, loanId).when().post(RETURN_LOAN_PATH);
    }
}
