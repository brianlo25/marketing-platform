package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.template.Channel;
import java.util.Collection;
import java.util.Map;

/**
 * Member contact details (mock-service). Contacts are personal data: never log them unmasked.
 */
public interface ContactDirectory {

    int MAX_BATCH = 500;

    /**
     * Contacts of the given users (at most {@link #MAX_BATCH}); unknown users are absent.
     *
     * @throws ContactsUnavailableException when the member system cannot be reached
     */
    Map<Long, Contact> contacts(Collection<Long> userIds);

    record Contact(long userId, String nickname, String phone, String email, String pushToken,
                   boolean marketingConsentSms, boolean marketingConsentEmail) {

        /**
         * Address for {@code channel}, or {@code null} when the user has none (skipped with NO_CONTACT).
         */
        public String recipient(Channel channel) {
            String value = switch (channel) {
                case APP_PUSH -> pushToken;
                case SMS -> phone;
                case EMAIL -> email;
                case IN_APP -> Long.toString(userId);
            };
            return value == null || value.isBlank() ? null : value;
        }
    }

    class ContactsUnavailableException extends RuntimeException {

        public ContactsUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
