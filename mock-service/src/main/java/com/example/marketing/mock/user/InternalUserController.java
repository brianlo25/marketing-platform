package com.example.marketing.mock.user;

import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Member list for audience-service's full sync (PRD AUD-002; docs/design/03-api.md section 5). Profile fields
 * only: contact details are never part of it.
 */
@Tag(name = "Internal: users")
@RestController
@RequestMapping("/internal/v1/users")
public class InternalUserController {

    /** Same limit as {@code MockUserInternalClient.MAX_PAGE_SIZE} in marketing-api. */
    static final int MAX_PAGE_SIZE = 1000;

    private final MockUserMapper mapper;

    public InternalUserController(MockUserMapper mapper) {
        this.mapper = mapper;
    }

    @Operation(summary = "Users in id order, cursor pagination", description = "size 1-1000; cursor = last id")
    @GetMapping
    public ApiResponse<CursorPage<UserProfileEvent>> list(@RequestParam(required = false) String cursor,
                                                          @RequestParam(defaultValue = "500") int size) {
        int limit = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        long after;
        try {
            after = cursor == null || cursor.isBlank() ? 0 : Long.parseLong(cursor);
        } catch (NumberFormatException e) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "cursor is invalid");
        }
        List<MockUser> page = mapper.findPage(after, limit + 1);
        boolean more = page.size() > limit;
        List<MockUser> items = more ? page.subList(0, limit) : page;
        return ApiResponse.ok(new CursorPage<>(items.stream().map(InternalUserController::toEvent).toList(),
                more ? items.get(items.size() - 1).getId().toString() : null));
    }

    @Operation(summary = "Contact details of up to 500 users", description = "Unknown ids are left out.")
    @org.springframework.web.bind.annotation.PostMapping("/contacts")
    public ApiResponse<List<com.example.marketing.api.user.UserContact>> contacts(
            @org.springframework.web.bind.annotation.RequestBody com.example.marketing.api.user.UserContactsRequest request) {
        if (request == null || request.userIds() == null || request.userIds().isEmpty()
                || request.userIds().size() > com.example.marketing.api.user.UserContactsRequest.MAX_USERS) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "userIds: 1-500 ids");
        }
        return ApiResponse.ok(mapper.findByIds(request.userIds()).stream()
                .map(u -> new com.example.marketing.api.user.UserContact(u.getId(), u.getNickname(), u.getPhone(),
                        u.getEmail(), u.getPushToken(), u.isMarketingConsentSms(), u.isMarketingConsentEmail()))
                .toList());
    }

    private static UserProfileEvent toEvent(MockUser user) {
        return new UserProfileEvent(user.getId(), user.getRegisterAt(), user.getMemberLevel(), user.getGender(),
                user.getBirthDate(), user.getCity(), user.getUpdatedAt());
    }
}
