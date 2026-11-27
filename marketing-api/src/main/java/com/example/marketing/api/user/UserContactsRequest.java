package com.example.marketing.api.user;

import java.util.List;

/**
 * Body of {@code POST /internal/v1/users/contacts}: at most {@link #MAX_USERS} ids, one reach shard.
 */
public record UserContactsRequest(List<Long> userIds) {

    public static final int MAX_USERS = 500;
}
