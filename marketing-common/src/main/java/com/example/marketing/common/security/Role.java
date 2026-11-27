package com.example.marketing.common.security;

/**
 * Admin roles. Each role includes the permissions of the roles below it: {@code ADMIN ⊇ APPROVER ⊇ OPERATOR}.
 */
public enum Role {

    OPERATOR(1),
    APPROVER(2),
    ADMIN(3);

    private final int rank;

    Role(int rank) {
        this.rank = rank;
    }

    /**
     * @return whether this role has at least the permissions of {@code required}
     */
    public boolean includes(Role required) {
        return rank >= required.rank;
    }

    /**
     * @return the role with this name, or {@code null} for an unknown or blank value
     */
    public static Role parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (Role role : values()) {
            if (role.name().equals(value.trim())) {
                return role;
            }
        }
        return null;
    }
}
