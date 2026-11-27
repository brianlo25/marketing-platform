package com.example.marketing.common.security;

/**
 * The authenticated admin of the current request. Declare it as a controller method parameter to receive it.
 */
public record AdminPrincipal(String adminId, Role role) {
}
