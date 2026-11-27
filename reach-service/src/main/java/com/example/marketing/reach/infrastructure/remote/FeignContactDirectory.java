package com.example.marketing.reach.infrastructure.remote;

import com.example.marketing.api.user.MockUserContactClient;
import com.example.marketing.api.user.UserContact;
import com.example.marketing.api.user.UserContactsRequest;
import com.example.marketing.reach.domain.port.ContactDirectory;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.cloud.client.circuitbreaker.CircuitBreaker;
import org.springframework.cloud.client.circuitbreaker.CircuitBreakerFactory;
import org.springframework.stereotype.Component;

/**
 * Contacts from the member system (mock-service), one shard per call.
 */
@Component
public class FeignContactDirectory implements ContactDirectory {

    static final String CIRCUIT_BREAKER = "user-contacts";

    private final MockUserContactClient client;
    private final CircuitBreaker circuitBreaker;

    public FeignContactDirectory(MockUserContactClient client, CircuitBreakerFactory<?, ?> circuitBreakers) {
        this.client = client;
        this.circuitBreaker = circuitBreakers.create(CIRCUIT_BREAKER);
    }

    @Override
    public Map<Long, Contact> contacts(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        List<UserContact> contacts = circuitBreaker.run(() -> {
            var response = client.contacts(new UserContactsRequest(List.copyOf(userIds)));
            if (response == null || response.code() != 0 || response.data() == null) {
                throw new IllegalStateException("Unexpected contacts answer");
            }
            return response.data();
        }, error -> {
            throw new ContactsUnavailableException("Member contacts are unavailable", error);
        });
        Map<Long, Contact> result = new HashMap<>();
        for (UserContact c : contacts) {
            result.put(c.userId(), new Contact(c.userId(), c.nickname(), c.phone(), c.email(), c.pushToken(),
                    c.marketingConsentSms(), c.marketingConsentEmail()));
        }
        return result;
    }
}
