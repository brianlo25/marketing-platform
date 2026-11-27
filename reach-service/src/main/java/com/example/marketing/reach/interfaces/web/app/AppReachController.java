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

    public AppReachController(ReceiptService receipts, ReachDtoMapper mapper) {
        this.receipts = receipts;
        this.mapper = mapper;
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
