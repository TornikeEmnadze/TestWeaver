package dev.testweaver.library;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class AssertionAccount implements ApplicationRunner {
    private final JdbcTemplate db;
    private final String password;

    AssertionAccount(JdbcTemplate db, @Value("${ASSERTION_DB_PASSWORD}") String password) {
        this.db = db;
        this.password = password;
        if (password.length() < 16) throw new IllegalArgumentException("Assertion password must have at least 16 characters");
    }

    @Override public void run(ApplicationArguments args) {
        String statement = db.queryForObject("SELECT format('ALTER ROLE library_assertions WITH LOGIN PASSWORD %L', ?::text)", String.class, password);
        db.execute(statement);
    }
}
