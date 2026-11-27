package com.example.marketing.audience.interfaces.web.admin;

import com.example.marketing.audience.application.TagService;
import com.example.marketing.audience.application.TagService.RawValue;
import com.example.marketing.audience.application.UserSyncService;
import com.example.marketing.audience.application.UserTagQueryService;
import com.example.marketing.audience.application.UserTagQueryService.UserTags;
import com.example.marketing.audience.domain.tag.TagCategory;
import com.example.marketing.audience.domain.tag.TagStatus;
import com.example.marketing.audience.interfaces.dto.AudienceDtoMapper;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.CreateTagRequest;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.SyncJobResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.TagResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.TagValueItem;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.TagValuesResponse;
import com.example.marketing.audience.interfaces.dto.AudienceDtos.UpdateTagRequest;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tags, user tag values and the full user sync (docs/design/03-api.md section 2.1).
 */
@Tag(name = "Admin: tags and users")
@RestController
@RequestMapping("/api/v1/admin")
@RequireRole(Role.OPERATOR)
public class AdminTagController {

    private final TagService tags;
    private final UserTagQueryService userTags;
    private final UserSyncService sync;
    private final AudienceDtoMapper mapper;

    public AdminTagController(TagService tags, UserTagQueryService userTags, UserSyncService sync,
                              AudienceDtoMapper mapper) {
        this.tags = tags;
        this.userTags = userTags;
        this.sync = sync;
        this.mapper = mapper;
    }

    @Operation(summary = "List tags")
    @GetMapping("/tags")
    public ApiResponse<List<TagResponse>> list(@RequestParam(required = false) TagCategory category,
                                               @RequestParam(required = false) TagStatus status) {
        return ApiResponse.ok(tags.list(category, status).stream().map(mapper::toResponse).toList());
    }

    @Operation(summary = "Tag detail with its operators")
    @GetMapping("/tags/{code}")
    public ApiResponse<TagResponse> get(@PathVariable String code) {
        return ApiResponse.ok(mapper.toResponse(tags.get(code)));
    }

    @Operation(summary = "Create a custom attribute tag")
    @RequireRole(Role.ADMIN)
    @PostMapping("/tags")
    public ApiResponse<TagResponse> create(AdminPrincipal admin, @Valid @RequestBody CreateTagRequest request) {
        return ApiResponse.ok(mapper.toResponse(tags.create(admin, request.code(), request.name(),
                request.description(), request.dataType(), request.enumValues(), request.ordered())));
    }

    @Operation(summary = "Change a tag", description = "Built-in tags: name and description only (20004). "
            + "ENUM options can only be appended.")
    @RequireRole(Role.ADMIN)
    @PutMapping("/tags/{code}")
    public ApiResponse<TagResponse> update(AdminPrincipal admin, @PathVariable String code,
                                           @Valid @RequestBody UpdateTagRequest request) {
        return ApiResponse.ok(mapper.toResponse(tags.update(admin, code, request.name(), request.description(),
                request.enumValues(), request.status())));
    }

    @Operation(summary = "Write custom tag values", description = "Body: [{userId, value}], at most 1,000; "
            + "value null removes the user's value. Type errors: 20005 with the failing entries.")
    @RequireRole(Role.ADMIN)
    @PutMapping("/tags/{code}/values")
    public ApiResponse<TagValuesResponse> writeValues(AdminPrincipal admin, @PathVariable String code,
                                                      @RequestBody List<TagValueItem> values) {
        List<RawValue> raw = values == null ? List.of()
                : values.stream().map(v -> v == null ? null : new RawValue(v.userId(), v.value())).toList();
        return ApiResponse.ok(new TagValuesResponse(tags.writeValues(admin, code, raw)));
    }

    @Operation(summary = "All tag values of a user and the last 30 days of behaviour")
    @GetMapping("/users/{userId}/tags")
    public ApiResponse<UserTags> userTags(@PathVariable long userId) {
        return ApiResponse.ok(userTags.userTags(userId));
    }

    @Operation(summary = "Start a full user sync from the member system", description = "20040 while one runs.")
    @RequireRole(Role.ADMIN)
    @PostMapping("/users/sync")
    public ApiResponse<SyncJobResponse> startSync(AdminPrincipal admin) {
        return ApiResponse.ok(mapper.toResponse(sync.start(admin)));
    }

    @Operation(summary = "Full user sync progress")
    @RequireRole(Role.ADMIN)
    @GetMapping("/users/sync/{jobId}")
    public ApiResponse<SyncJobResponse> sync(@PathVariable long jobId) {
        return ApiResponse.ok(mapper.toResponse(sync.get(jobId)));
    }
}
