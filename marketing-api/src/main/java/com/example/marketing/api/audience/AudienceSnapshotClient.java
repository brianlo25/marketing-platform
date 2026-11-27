package com.example.marketing.api.audience;

import com.example.marketing.api.ServiceNames;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.CursorPage;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Snapshots for reach task executions (docs/design/03-api.md section 2.4): a one-off snapshot of a DYNAMIC
 * audience, its state, and its members in ascending user id order. Settings are keyed by {@link #CONTEXT_ID}.
 */
@FeignClient(name = ServiceNames.AUDIENCE, contextId = AudienceSnapshotClient.CONTEXT_ID,
        path = "/internal/v1/snapshots")
public interface AudienceSnapshotClient {

    String CONTEXT_ID = "audienceSnapshotClient";
    int MAX_PAGE_SIZE = 1000;

    @PostMapping
    ApiResponse<SnapshotStatusResponse> create(@RequestBody SnapshotCreateRequest request);

    @GetMapping("/{snapshotId}")
    ApiResponse<SnapshotStatusResponse> get(@PathVariable("snapshotId") long snapshotId);

    /**
     * Members after {@code cursor} (exclusive; {@code null} = from the start); {@code nextCursor} is the last id.
     */
    @GetMapping("/{snapshotId}/members")
    ApiResponse<CursorPage<Long>> members(@PathVariable("snapshotId") long snapshotId,
                                          @RequestParam(value = "cursor", required = false) String cursor,
                                          @RequestParam("size") int size);
}
