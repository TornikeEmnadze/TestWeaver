package dev.testweaver.generated.db;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.testweaver.generated.config.TestConfig;
import dev.testweaver.generated.db.models.*;
import dev.testweaver.generated.reporting.ExecutionReport;
import java.sql.*;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;

public final class LibraryRepository {
    private final TestConfig config;
    private final ExecutionReport report;
    private final JsonNode mappings;

    public LibraryRepository(TestConfig config, ExecutionReport report) throws Exception {
        this.config = config;
        this.report = report;
        try (var stream = LibraryRepository.class.getResourceAsStream("/db-checks.json")) {
            if (stream == null) throw new IllegalStateException("Missing approved DB mappings");
            mappings = new ObjectMapper().readTree(stream).path("queries");
        }
    }

    public BookState findBook(String bookId) throws Exception {
        return query("book-by-id", bookId, rs -> new BookState(rs.getString("title"), rs.getString("vendorId"),
                rs.getInt("totalCopies"), rs.getInt("availableCopies")));
    }

    public LoanState findLoan(String loanId) throws Exception {
        return query("loan-by-id", loanId, rs -> new LoanState(rs.getString("status")));
    }

    public CountState countLoansForBook(String bookId) throws Exception {
        return query("loan-count-by-book", bookId, rs -> new CountState(rs.getLong("count")));
    }

    public CountState countBooksByIsbn(String isbn) throws Exception {
        return query("book-count-by-isbn", isbn, rs -> new CountState(rs.getLong("count")));
    }

    private <T> T query(String id, String parameter, RowMapper<T> mapper) throws Exception {
        JsonNode mapping = mappings.path(id);
        if (!mapping.hasNonNull("sql")) throw new IllegalStateException("Unknown DB mapping: " + id);
        report.database(id, Map.of(mapping.path("parameter").asText(), parameter), null);
        Properties properties = new Properties();
        properties.setProperty("user", config.dbUser());
        properties.setProperty("password", config.dbPassword());
        properties.setProperty("connectTimeout", "3");
        properties.setProperty("socketTimeout", "3");
        try (Connection connection = DriverManager.getConnection(config.jdbcUrl(), properties)) {
            connection.setReadOnly(true);
            try (PreparedStatement statement = connection.prepareStatement(mapping.path("sql").asText())) {
                statement.setQueryTimeout(3);
                statement.setMaxRows(2);
                if (mapping.path("type").asText().equals("uuid")) statement.setObject(1, UUID.fromString(parameter));
                else statement.setString(1, parameter);
                statement.setObject(2, UUID.fromString(config.runId()));
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) throw new AssertionError("DB check returned no row: " + id);
                    T result = mapper.read(rows);
                    if (rows.next()) throw new AssertionError("DB check returned multiple rows: " + id);
                    report.database(id, Map.of(mapping.path("parameter").asText(), parameter), result);
                    return result;
                }
            }
        }
    }

    @FunctionalInterface private interface RowMapper<T> { T read(ResultSet rows) throws SQLException; }
}
