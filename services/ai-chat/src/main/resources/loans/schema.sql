-- Day 9: practice table for the loan lookup tool. Fake data only, lives in RAM (H2), gone on restart.
CREATE TABLE loan (
    loan_id      VARCHAR(10)   PRIMARY KEY,
    borrower     VARCHAR(100)  NOT NULL,
    amount       DECIMAL(12,2) NOT NULL,
    outstanding  DECIMAL(12,2) NOT NULL,
    status       VARCHAR(10)   NOT NULL,
    next_due     DATE
);
