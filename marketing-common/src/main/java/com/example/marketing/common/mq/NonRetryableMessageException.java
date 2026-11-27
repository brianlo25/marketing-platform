package com.example.marketing.common.mq;

/**
 * Thrown by a consumer when retrying cannot help (e.g. the referenced data does not exist and never will); the
 * message goes straight to the application DLQ (ADR-0005).
 */
public class NonRetryableMessageException extends RuntimeException {

    public NonRetryableMessageException(String message) {
        super(message);
    }

    public NonRetryableMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
