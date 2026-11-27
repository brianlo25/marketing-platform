package com.example.marketing.api.user;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import java.util.List;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Member contact lookup for reach dispatch (docs/design/03-api.md section 5). Contacts never travel in events;
 * reach asks for one shard at a time. Unknown ids are left out of the answer. Settings are keyed by
 * {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.MOCK, contextId = MockUserContactClient.CONTEXT_ID, path = "/internal/v1/users")
public interface MockUserContactClient {

    String CONTEXT_ID = "mockUserContactClient";

    @PostMapping("/contacts")
    ApiResponse<List<UserContact>> contacts(@RequestBody UserContactsRequest request);
}
