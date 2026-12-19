package com.aiengineeringlab.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Day 9: the fake H2 loan table on its own, without any model. */
class LoanRepositoryTest {

    private final LoanRepository repository = new LoanRepository();

    @AfterEach
    void closeDatabase() {
        repository.shutdown();
    }

    @Test
    void findsAnActiveLoan() {
        Loan loan = repository.findById("L-1001").orElseThrow();

        assertThat(loan.borrower()).isEqualTo("Lakshmi SHG, Eluru");
        assertThat(loan.status()).isEqualTo("ACTIVE");
        assertThat(loan.nextDue()).isEqualTo(LocalDate.of(2027, 1, 5));
    }

    @Test
    void closedLoanHasNoNextDueDate() {
        assertThat(repository.findById("L-1003").orElseThrow().nextDue()).isNull();
    }

    @Test
    void unknownIdIsEmptyNotAnException() {
        assertThat(repository.findById("L-9999")).isEmpty();
    }

    @Test
    void sqlInTheIdIsTreatedAsPlainText() {
        // The id goes in as a ? parameter, so this is just a strange id that matches nothing.
        assertThat(repository.findById("L-1001' OR '1'='1")).isEmpty();
    }
}
