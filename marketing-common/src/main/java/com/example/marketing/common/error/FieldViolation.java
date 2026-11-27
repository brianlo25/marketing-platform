package com.example.marketing.common.error;

/**
 * One validation failure, returned in {@code ApiResponse.data} for 400 responses.
 */
public record FieldViolation(String field, String message) {
}
