package com.example.meetingminutes.dto;

import java.util.List;

public record ErrorResponse(String error, String code, List<FieldViolation> details) {
    public ErrorResponse(String error, String code) {
        this(error, code, null);
    }

    public record FieldViolation(String field, String message) {}
}
