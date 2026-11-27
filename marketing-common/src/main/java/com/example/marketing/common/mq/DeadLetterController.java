package com.example.marketing.common.mq;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.outbox.OutboxMapper;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * DLQ query and resend (docs/design/03-api.md section 4, ADR-0005). The gateway maps
 * {@code /api/v1/admin/dlq/{service}/**} to {@code /api/v1/admin/dlq/**} of the owning service.
 * A resent message reaches every consumer group of the topic, which is safe because all consumers are idempotent.
 */
@RestController
@RequestMapping("/api/v1/admin/dlq")
@RequireRole(Role.ADMIN)
public class DeadLetterController {

    private final DeadLetterMapper deadLetters;
    private final OutboxMapper outbox;
    private final DefaultMQProducer producer;
    private final Clock clock;

    public DeadLetterController(DeadLetterMapper deadLetters, OutboxMapper outbox, DefaultMQProducer producer,
                                Clock clock) {
        this.deadLetters = deadLetters;
        this.outbox = outbox;
        this.producer = producer;
        this.clock = clock;
    }

    @GetMapping("/messages")
    public ApiResponse<PageResult<DeadLetter>> search(
            @RequestParam(required = false) String consumerGroup,
            @RequestParam(required = false) DeadLetterStatus status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        PageQuery pageQuery = PageQuery.of(page, size);
        DeadLetterQuery query = new DeadLetterQuery(consumerGroup == null || consumerGroup.isBlank() ? null
                : consumerGroup, status, from == null ? null : from.toInstant(), to == null ? null : to.toInstant());
        int total = deadLetters.count(query);
        List<DeadLetter> items = total == 0 ? List.of()
                : deadLetters.search(query, pageQuery.offset(), pageQuery.size());
        return ApiResponse.ok(new PageResult<>(items, total, pageQuery.page(), pageQuery.size()));
    }

    @GetMapping("/messages/{id}")
    public ApiResponse<DeadLetter> get(@PathVariable long id) {
        return ApiResponse.ok(load(id));
    }

    /**
     * Sends the original body again with the original topic, tag and keys; status becomes {@code RESENT}.
     */
    @PostMapping("/messages/{id}/resend")
    public ApiResponse<DeadLetter> resend(AdminPrincipal admin, @PathVariable long id) throws Exception {
        DeadLetter deadLetter = load(id);
        requireNew(deadLetter);
        Message message = new Message(deadLetter.getTopic(), deadLetter.getTag(), deadLetter.getMsgKey(),
                deadLetter.getPayload().getBytes(StandardCharsets.UTF_8));
        try {
            producer.send(message, 3000);
        } catch (Exception e) {
            throw new BizException(CommonErrorCode.DEPENDENCY_UNAVAILABLE, "Message broker unavailable", null, e);
        }
        mark(admin, deadLetter, DeadLetterStatus.RESENT);
        return ApiResponse.ok(load(id));
    }

    @PostMapping("/messages/{id}/ignore")
    public ApiResponse<DeadLetter> ignore(AdminPrincipal admin, @PathVariable long id) {
        DeadLetter deadLetter = load(id);
        requireNew(deadLetter);
        mark(admin, deadLetter, DeadLetterStatus.IGNORED);
        return ApiResponse.ok(load(id));
    }

    /**
     * {@code FAILED} outbox record → {@code NEW}; the relay's next scan sends it.
     */
    @PostMapping("/outbox/{id}/resend")
    public ApiResponse<Void> resendOutbox(@PathVariable long id) {
        if (outbox.findById(id) == null) {
            throw new BizException(CommonErrorCode.DLQ_MESSAGE_NOT_FOUND, "Outbox record not found");
        }
        if (outbox.resetFailed(id, now()) != 1) {
            throw new BizException(CommonErrorCode.DLQ_MESSAGE_ALREADY_HANDLED, "Only FAILED records can be resent");
        }
        return ApiResponse.ok();
    }

    private void mark(AdminPrincipal admin, DeadLetter deadLetter, DeadLetterStatus status) {
        if (deadLetters.markHandled(deadLetter.getId(), status, admin.adminId(), now()) != 1) {
            throw new BizException(CommonErrorCode.DLQ_MESSAGE_ALREADY_HANDLED);
        }
    }

    private DeadLetter load(long id) {
        DeadLetter deadLetter = deadLetters.findById(id);
        if (deadLetter == null) {
            throw new BizException(CommonErrorCode.DLQ_MESSAGE_NOT_FOUND);
        }
        return deadLetter;
    }

    private static void requireNew(DeadLetter deadLetter) {
        if (deadLetter.getStatus() != DeadLetterStatus.NEW) {
            throw new BizException(CommonErrorCode.DLQ_MESSAGE_ALREADY_HANDLED);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
