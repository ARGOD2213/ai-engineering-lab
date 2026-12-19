package com.aiengineeringlab.chat;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Day 9: one row of the fake loan table. nextDue is null for a closed loan. */
record Loan(String loanId, String borrower, BigDecimal amount, BigDecimal outstanding, String status,
            LocalDate nextDue) {
}
