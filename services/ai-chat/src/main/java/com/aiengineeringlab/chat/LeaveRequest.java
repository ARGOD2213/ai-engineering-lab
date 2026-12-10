package com.aiengineeringlab.chat;

import java.time.LocalDate;

/**
 * Day 4: the Java shape we want the model's answer in.
 * Spring AI reads these fields, tells the model to reply as matching JSON,
 * then turns that JSON back into this record (like Jackson does for a @RequestBody).
 */
public record LeaveRequest(
        String employeeName,
        LeaveType leaveType,
        LocalDate fromDate,
        LocalDate toDate,
        int days,
        String reason) {

    public enum LeaveType { CASUAL, SICK, EARNED, OTHER }
}
