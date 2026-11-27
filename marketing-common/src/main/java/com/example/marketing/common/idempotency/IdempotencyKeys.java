package com.example.marketing.common.idempotency;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import java.util.regex.Pattern;

/**
 * {@code Idempotency-Key} header rules (docs/design/03-api.md section 0.2): 8-64 characters of
 * {@code [A-Za-z0-9-]}.
 */
public final class IdempotencyKeys {

    public static final String HEADER = "Idempotency-Key";
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9-]{8,64}");

    private IdempotencyKeys() {
    }

    public static boolean isValid(String key) {
        return key != null && FORMAT.matcher(key).matches();
    }

    /**
     * @throws BizException {@code IDEMPOTENCY_KEY_INVALID} when the key does not match the format
     */
    public static String requireValid(String key) {
        if (!isValid(key)) {
            throw new BizException(CommonErrorCode.IDEMPOTENCY_KEY_INVALID,
                    "Idempotency-Key must be 8-64 characters of letters, digits and '-'");
        }
        return key;
    }
}
