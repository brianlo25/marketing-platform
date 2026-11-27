package com.example.marketing.api.user;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Member system user list for the audience full sync (PRD AUD-002; docs/design/03-api.md section 5). Settings
 * are keyed by {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.MOCK, contextId = MockUserInternalClient.CONTEXT_ID, path = "/internal/v1/users")
public interface MockUserInternalClient {

    String CONTEXT_ID = "mockUserInternalClient";
    int MAX_PAGE_SIZE = 1000;

    /**
     * Users in ascending id order after {@code cursor}; items carry all profile fields and {@code updatedAt}.
     */
    @GetMapping
    ApiResponse<CursorPage<UserProfileEvent>> list(@RequestParam(value = "cursor", required = false) String cursor,
                                                   @RequestParam("size") int size);
}
