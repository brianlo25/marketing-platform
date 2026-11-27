package com.example.marketing.mock.event;

import com.example.marketing.api.user.UserBehaviorEvent;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.mock.support.UserEventPublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Behaviour events of the simulated shop (PRD PLT-011; docs/design/03-api.md section 5): {@code PAGE_VIEW},
 * {@code CART_ADD} and {@code LOGIN} on {@code MKT_USER_EVENT}. {@code occurredAt} may be in the past, to build
 * behaviour history for demos and tests. Paid orders arrive with the order API (M5).
 */
@Tag(name = "Mock: behaviour events")
@RestController
@RequestMapping("/mock/v1/events")
public class MockEventController {

    static final int MAX_BATCH = 1000;

    private final UserEventPublisher publisher;
    private final Clock clock;

    public MockEventController(UserEventPublisher publisher, Clock clock) {
        this.publisher = publisher;
        this.clock = clock;
    }

    @Operation(summary = "Send one behaviour event")
    @PostMapping
    public ApiResponse<SentResponse> send(@Valid @RequestBody EventRequest request) {
        publish(List.of(request));
        return ApiResponse.ok(new SentResponse(1));
    }

    @Operation(summary = "Send up to 1,000 behaviour events")
    @PostMapping("/batch")
    public ApiResponse<SentResponse> batch(@Valid @RequestBody BatchRequest request) {
        publish(request.events());
        return ApiResponse.ok(new SentResponse(request.events().size()));
    }

    private void publish(List<EventRequest> events) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        // the envelope carries one type and occurredAt, so events are sent in groups of equal type and time
        Map<String, Map<Instant, List<EventRequest>>> grouped = events.stream().collect(Collectors.groupingBy(
                EventRequest::type, Collectors.groupingBy(e -> e.occurredAt() == null ? now : e.occurredAt())));
        grouped.forEach((type, byTime) -> byTime.forEach((occurredAt, group) -> publisher.publishAll(type,
                group.stream().map(MockEventController::payload).toList(), occurredAt)));
    }

    private static UserBehaviorEvent payload(EventRequest request) {
        Map<String, Object> attributes = request.attributes() == null ? Map.of() : request.attributes();
        Function<String, String> text = key -> attributes.get(key) == null ? null : attributes.get(key).toString();
        Long campaignId = text.apply("campaignId") == null ? null : Long.parseLong(text.apply("campaignId"));
        Integer quantity = text.apply("quantity") == null ? null : Integer.parseInt(text.apply("quantity"));
        return new UserBehaviorEvent(request.userId(), text.apply("page"), campaignId, text.apply("skuId"),
                quantity);
    }

    /**
     * @param attributes {@code page}, {@code campaignId} (PAGE_VIEW); {@code skuId}, {@code quantity} (CART_ADD)
     */
    public record EventRequest(@NotNull @Positive Long userId,
                               @NotNull @Pattern(regexp = "PAGE_VIEW|CART_ADD|LOGIN") String type,
                               Map<String, Object> attributes, Instant occurredAt) {
    }

    public record BatchRequest(@NotEmpty @Size(max = MAX_BATCH) List<@Valid EventRequest> events) {
    }

    public record SentResponse(int sent) {
    }
}
