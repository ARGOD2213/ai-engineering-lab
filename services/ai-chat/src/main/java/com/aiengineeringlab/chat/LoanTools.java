package com.aiengineeringlab.chat;

import java.util.Optional;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Day 9: a tool that takes an input and can fail.
 *
 * How the value gets in: Spring AI tells the model "getLoanStatus takes loanId, a string" (a JSON schema built
 * from the parameter and its @ToolParam description). The model replies with {"loanId": "L-1001"}, and Spring AI
 * turns that JSON into the String argument, the same way @RequestParam turns ?loanId=L-1001 into a String.
 *
 * Three outcomes, three ways of answering:
 * 1. Found      -> return the facts as text.
 * 2. Not found  -> return a clear NOT_FOUND line. This is a normal answer, not an error, so we do not throw.
 * 3. Bad input  -> throw IllegalArgumentException. Spring AI catches it and sends only the exception MESSAGE back
 *                  to the model as the tool result, so the model can ask the user to fix the id. The HTTP call
 *                  does not fail. Because the model sees the message, never put SQL, stack traces or secrets in it.
 */
@Component
class LoanTools {

    private final LoanRepository loanRepository;

    LoanTools(LoanRepository loanRepository) {
        this.loanRepository = loanRepository;
    }

    @Tool(description = "Look up one SHG loan by its id and return borrower, amount, outstanding balance, status "
            + "and next due date. Returns a line starting with NOT_FOUND when no loan has that id.")
    String getLoanStatus(@ToolParam(description = "Loan id in the form L- and 4 digits, for example L-1001")
                         String loanId) {
        System.out.println("[tool] getLoanStatus(" + loanId + ")");

        String id = loanId == null ? "" : loanId.trim().toUpperCase();
        if (!id.matches("L-\\d{4}")) {
            throw new IllegalArgumentException(
                    "Loan id '" + loanId + "' is not valid. A loan id looks like L-1001.");
        }

        Optional<Loan> found = loanRepository.findById(id);
        if (found.isEmpty()) {
            return "NOT_FOUND: there is no loan with id " + id + ". Do not guess any details; "
                    + "ask the user to check the id.";
        }

        Loan loan = found.get();
        String nextDue = loan.nextDue() == null ? "none" : loan.nextDue().toString();
        return "Loan " + loan.loanId()
                + ": borrower " + loan.borrower()
                + ", amount " + loan.amount()
                + ", outstanding " + loan.outstanding()
                + ", status " + loan.status()
                + ", next due " + nextDue;
    }
}
