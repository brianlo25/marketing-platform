package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.profile.MemberLevel;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code user_profile}.
 */
@Getter
@Setter
public class UserProfilePO {

    private Long userId;
    private MemberLevel memberLevel;
    private String gender;
    private LocalDate birthDate;
    private String city;
    private Instant registerAt;
    private int totalOrderCount;
    private Instant sourceUpdatedAt;
    private Instant createdAt;
    private Instant updatedAt;
}
