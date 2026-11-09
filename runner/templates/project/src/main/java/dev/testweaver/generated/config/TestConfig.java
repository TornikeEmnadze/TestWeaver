package dev.testweaver.generated.config;

import java.io.InputStream;
import java.util.Properties;
import java.util.UUID;

public record TestConfig(String apiBaseUrl, String runId, String jdbcUrl, String dbUser, String dbPassword) {
    public static TestConfig fromEnvironment() throws Exception {
        Properties defaults = new Properties();
        try (InputStream stream = TestConfig.class.getResourceAsStream("/test.properties")) {
            if (stream == null) throw new IllegalStateException("Missing test.properties");
            defaults.load(stream);
        }
        String run = required("RUN_ID");
        UUID.fromString(run);
        return new TestConfig(setting("API_BASE_URL", defaults, "api.baseUrl"), run,
                setting("DB_JDBC_URL", defaults, "db.jdbcUrl"), setting("DB_USER", defaults, "db.user"),
                required("DB_PASSWORD"));
    }

    private static String setting(String env, Properties defaults, String key) {
        String value = System.getenv(env);
        return value == null || value.isBlank() ? defaults.getProperty(key) : value;
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing environment variable: " + name);
        return value;
    }

    @Override public String toString() {
        return "TestConfig[apiBaseUrl=" + apiBaseUrl + ", runId=" + runId + ", credentials=redacted]";
    }
}
