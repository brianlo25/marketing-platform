package com.example.marketing.mock.order;

import com.example.marketing.api.user.OrderPaidEvent;
import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.mock.support.UserEventPublisher;
import com.example.marketing.mock.user.MockUserMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Simulated checkout (PRD PLT-011; docs/design/03-api.md section 5): records a paid order and announces it as
 * {@code ORDER_PAID} (coupon redemption, conversion attribution, behaviour aggregation).
 */
@Tag(name = "Mock: orders")
@RestController
@RequestMapping("/mock/v1/orders")
public class MockOrderController {

    private final MockOrderMapper orders;
    private final MockUserMapper users;
    private final UserEventPublisher publisher;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public MockOrderController(MockOrderMapper orders, MockUserMapper users, UserEventPublisher publisher,
                               IdGenerator idGenerator, Clock clock) {
        this.orders = orders;
        this.users = users;
        this.publisher = publisher;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    @Operation(summary = "Pay an order", description = "Sends ORDER_PAID with the coupons used.")
    @PostMapping
    public ApiResponse<OrderPaidEvent> pay(@Valid @RequestBody OrderRequest request) {
        if (users.findById(request.userId()) == null) {
            throw new BizException(CommonErrorCode.NOT_FOUND, "user " + request.userId() + " does not exist");
        }
        Instant paidAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        List<Long> coupons = request.couponIds() == null ? List.of() : List.copyOf(request.couponIds());
        OrderPaidEvent order = new OrderPaidEvent(request.userId(), idGenerator.nextId(), request.amount(), coupons,
                paidAt);
        orders.insert(order.orderId(), order.userId(), order.amount(), coupons.stream().map(String::valueOf)
                .toList().toString(), paidAt);
        publisher.publish(UserEventTypes.ORDER_PAID, order, paidAt);
        return ApiResponse.ok(order);
    }

    public record OrderRequest(@NotNull Long userId, @NotNull @DecimalMin("0.00") BigDecimal amount,
                               @Size(max = 10) List<Long> couponIds) {
    }
}
