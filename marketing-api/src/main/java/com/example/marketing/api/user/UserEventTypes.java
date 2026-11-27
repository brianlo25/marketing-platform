package com.example.marketing.api.user;

/**
 * {@code eventType} / tag values of {@code MKT_USER_EVENT} (docs/design/04-mq.md section 4.2).
 */
public final class UserEventTypes {

    public static final String USER_REGISTERED = "USER_REGISTERED";
    public static final String USER_PROFILE_UPDATED = "USER_PROFILE_UPDATED";
    public static final String LOGIN = "LOGIN";
    public static final String PAGE_VIEW = "PAGE_VIEW";
    public static final String CART_ADD = "CART_ADD";
    public static final String ORDER_PAID = "ORDER_PAID";

    private UserEventTypes() {
    }
}
