package com.example.marketing.common.security;

/**
 * Identity headers injected by the gateway after JWT verification (docs/design/01-architecture.md section 6).
 * The gateway strips client-supplied copies, so services trust these values.
 */
public final class IdentityHeaders {

    public static final String ADMIN_ID = "X-Admin-Id";
    public static final String ADMIN_ROLE = "X-Admin-Role";
    public static final String USER_ID = "X-User-Id";
    public static final String DEVICE_ID = "X-Device-Id";
    public static final String CLIENT_IP = "X-Client-Ip";

    private IdentityHeaders() {
    }
}
