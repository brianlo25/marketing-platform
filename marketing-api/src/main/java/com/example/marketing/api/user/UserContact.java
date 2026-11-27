package com.example.marketing.api.user;

/**
 * Contact details of one member (docs/design/03-api.md section 5). Personal data: callers must not log phone or
 * email unmasked (CLAUDE.md section 7).
 */
public record UserContact(Long userId, String nickname, String phone, String email, String pushToken,
                          boolean marketingConsentSms, boolean marketingConsentEmail) {
}
