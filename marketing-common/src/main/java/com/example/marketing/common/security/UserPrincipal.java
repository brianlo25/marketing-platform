package com.example.marketing.common.security;

/**
 * The end user of an app request, from the gateway identity headers. Declare it as a controller method parameter
 * to receive it; a missing or malformed {@code X-User-Id} fails with {@code UNAUTHORIZED}.
 *
 * @param deviceId optional {@code X-Device-Id}
 * @param clientIp optional {@code X-Client-Ip}
 */
public record UserPrincipal(long userId, String deviceId, String clientIp) {
}
