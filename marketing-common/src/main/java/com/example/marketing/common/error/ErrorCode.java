package com.example.marketing.common.error;

/**
 * Business error code. Ranges: campaign 1xxxx, audience 2xxxx, reach 3xxxx, platform 9xxxx.
 */
public interface ErrorCode {

    int code();

    String defaultMessage();

    /**
     * HTTP status returned together with this code.
     */
    int httpStatus();
}
