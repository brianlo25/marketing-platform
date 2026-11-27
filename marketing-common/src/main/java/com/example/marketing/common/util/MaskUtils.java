package com.example.marketing.common.util;

/**
 * Masks personal data before it is logged or shown in admin lists (PRD 7.4.3).
 */
public final class MaskUtils {

    private static final String MASK = "***";

    private MaskUtils() {
    }

    /**
     * {@code 0912345678 -> 0912***678}; values shorter than 7 characters are fully masked.
     */
    public static String phone(String phone) {
        if (phone == null || phone.isEmpty()) {
            return phone;
        }
        if (phone.length() < 7) {
            return MASK;
        }
        return phone.substring(0, 4) + MASK + phone.substring(phone.length() - 3);
    }

    /**
     * {@code alice@example.com -> a***@example.com}; malformed values are fully masked.
     */
    public static String email(String email) {
        if (email == null || email.isEmpty()) {
            return email;
        }
        int at = email.indexOf('@');
        if (at <= 0 || at == email.length() - 1) {
            return MASK;
        }
        return email.charAt(0) + MASK + email.substring(at);
    }
}
