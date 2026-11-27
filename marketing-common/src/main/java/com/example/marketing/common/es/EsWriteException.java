package com.example.marketing.common.es;

/**
 * A bulk write failed for a reason other than a version conflict; MQ consumers let it propagate so the message
 * is retried.
 */
public class EsWriteException extends RuntimeException {

    public EsWriteException(String message, Throwable cause) {
        super(message, cause);
    }
}
