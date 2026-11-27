package com.example.marketing.mock.user;

import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code mock_user}: a simulated member with fake contact details.
 */
@Getter
@Setter
public class MockUser {

    private Long id;
    private String nickname;
    private String phone;
    private String email;
    private String pushToken;
    private String memberLevel;
    private String gender;
    private LocalDate birthDate;
    private String city;
    private Instant registerAt;
    private boolean marketingConsentSms;
    private boolean marketingConsentEmail;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
