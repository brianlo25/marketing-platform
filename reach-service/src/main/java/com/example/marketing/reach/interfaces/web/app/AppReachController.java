package com.example.marketing.reach.interfaces.web.app;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.security.UserPrincipal;
import com.example.marketing.reach.application.ReceiptService;
import com.example.marketing.reach.domain.message.ReceiptType;
import com.example.marketing.reach.interfaces.dto.ReachDtoMapper;
import com.example.marketing.reach.interfaces.dto.ReachDtos.InboxItem;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * User side of reach (docs/design/03-api.md section 3.4): inbox, opens and clicks. A message of another user is
 * {@code 30020}, as if it did not exist.
 */
@Tag(name = "App: reach")
@RestController
@RequestMapping("/api/v1/app")
public class AppReachController {

    private final ReceiptService receipts;
    private final ReachDtoMapper mapper;
    private final com.example.marketing.reach.domain.message.SubscriptionRepository subscriptions;

    public AppReachController(ReceiptService receipts, ReachDtoMapper mapper,
                              com.example.marketing.reach.domain.message.SubscriptionRepository subscriptions) {
        this.receipts = receipts;
        this.mapper = mapper;
        this.subscriptions = subscriptions;
    }

    @Operation(summary = "My marketing subscriptions per channel (PRD RCH-020)")
    @GetMapping("/reach/subscriptions")
    public ApiResponse<java.util.Map<com.example.marketing.reach.domain.template.Channel, Boolean>> subscriptions(
            UserPrincipal user) {
        java.util.Set<com.example.marketing.reach.domain.template.Channel> off =
                subscriptions.unsubscribedChannels(user.userId());
        java.util.Map<com.example.marketing.reach.domain.template.Channel, Boolean> result =
                new java.util.EnumMap<>(com.example.marketing.reach.domain.template.Channel.class);
        for (com.example.marketing.reach.domain.template.Channel channel
                : com.example.marketing.reach.domain.template.Channel.values()) {
            result.put(channel, !off.contains(channel));
        }
        return ApiResponse.ok(result);
    }

    @Operation(summary = "Turn the marketing messages of a channel on or off")
    @org.springframework.web.bind.annotation.PutMapping("/reach/subscriptions/{channel}")
    public ApiResponse<Void> subscribe(UserPrincipal user,
                                       @PathVariable com.example.marketing.reach.domain.template.Channel channel,
                                       @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody
                                       com.example.marketing.reach.interfaces.dto.ReachDtos.SubscriptionRequest request) {
        subscriptions.save(user.userId(), channel, request.subscribed());
        return ApiResponse.ok(null);
    }

    @Operation(summary = "My in-app messages, newest first", description = "Cursor = last messageId.")
    @GetMapping("/inbox")
    public ApiResponse<CursorPage<InboxItem>> inbox(UserPrincipal user,
                                                    @RequestParam(required = false) Long cursor,
                                                    @RequestParam(required = false) Integer size) {
        CursorPage<com.example.marketing.reach.domain.message.ReachMessage> page =
                receipts.inbox(user.userId(), cursor, size);
        return ApiResponse.ok(new CursorPage<>(page.items().stream().map(mapper::toInboxItem).toList(),
                page.nextCursor()));
    }

    @Operation(summary = "Mark an in-app message read (= opened)")
    @PostMapping("/inbox/{messageId}/read")
    public ApiResponse<Void> read(UserPrincipal user, @PathVariable long messageId) {
        receipts.read(user.userId(), messageId);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "Report an open (push opened)")
    @PostMapping("/reach/messages/{messageId}/open")
    public ApiResponse<Void> open(UserPrincipal user, @PathVariable long messageId) {
        receipts.report(user.userId(), messageId, ReceiptType.OPENED);
        return ApiResponse.ok(null);
    }

    @Operation(summary = "Report a click")
    @PostMapping("/reach/messages/{messageId}/click")
    public ApiResponse<Void> click(UserPrincipal user, @PathVariable long messageId) {
        receipts.report(user.userId(), messageId, ReceiptType.CLICKED);
        return ApiResponse.ok(null);
    }
}
