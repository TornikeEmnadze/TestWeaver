package dev.testweaver.generated.data;

public final class ApiConstants {
    private ApiConstants() {}
    public static final String JSON_CONTENT_TYPE = "application/json";
    public static final String RUN_HEADER = "X-Test-Run-Id";
    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    public static final String MEMBERS_PATH = "/members";
    public static final String IMPORT_BOOK_PATH = "/books/import";
    public static final String LOANS_PATH = "/loans";
    public static final String RETURN_LOAN_PATH = "/loans/{loanId}/return";
    public static final String LOAN_ID_PARAMETER = "loanId";
    public static final String CREATE_MEMBER_OPERATION = "createMember";
    public static final String IMPORT_BOOK_OPERATION = "importBook";
    public static final String BORROW_BOOK_OPERATION = "borrowBook";
    public static final String RETURN_LOAN_OPERATION = "returnLoan";
    public static final String CONNECT_TIMEOUT_PARAMETER = "http.connection.timeout";
    public static final String SOCKET_TIMEOUT_PARAMETER = "http.socket.timeout";
    public static final int CONNECT_TIMEOUT_MS = 3000;
    public static final int SOCKET_TIMEOUT_MS = 6000;
}
