package com.aiengineeringlab.chat;

import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.stereotype.Repository;

/**
 * Day 9: fake loans in a small H2 database that lives in RAM.
 *
 * It is created here on purpose instead of as a Spring DataSource bean: the app's real DataSource is PostgreSQL
 * (chat memory, Day 5), and a second DataSource bean would make Spring Boot stop configuring that one.
 * This H2 is private to this class, filled from loans/schema.sql and loans/data.sql, and gone on restart.
 */
@Repository
class LoanRepository {

    private final EmbeddedDatabase database;
    private final JdbcTemplate jdbc;

    LoanRepository() {
        this.database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true)          // every instance (and every test) gets its own database
                .addScript("loans/schema.sql")
                .addScript("loans/data.sql")
                .build();
        this.jdbc = new JdbcTemplate(database);
    }

    /** Empty when there is no loan with this id. Uses a ? parameter, never string concatenation (SQL injection). */
    Optional<Loan> findById(String loanId) {
        List<Loan> rows = jdbc.query(
                "SELECT loan_id, borrower, amount, outstanding, status, next_due FROM loan WHERE loan_id = ?",
                (rs, rowNum) -> new Loan(
                        rs.getString("loan_id"),
                        rs.getString("borrower"),
                        rs.getBigDecimal("amount"),
                        rs.getBigDecimal("outstanding"),
                        rs.getString("status"),
                        rs.getObject("next_due", java.time.LocalDate.class)),
                loanId);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(rows.get(0));
    }

    @PreDestroy
    void shutdown() {
        database.shutdown();
    }
}
