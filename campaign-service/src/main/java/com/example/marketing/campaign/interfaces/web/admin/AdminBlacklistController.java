package com.example.marketing.campaign.interfaces.web.admin;

import com.example.marketing.campaign.application.CampaignSettingsService;
import com.example.marketing.campaign.application.CampaignSettingsService.SettingView;
import com.example.marketing.campaign.application.participation.BlacklistService;
import com.example.marketing.campaign.domain.participation.BlacklistEntry.BlacklistType;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtoMapper;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.BlacklistRequest;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.BlacklistResponse;
import com.example.marketing.campaign.interfaces.dto.ParticipationDtos.SettingRequest;
import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.api.PageQuery;
import com.example.marketing.common.api.PageResult;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Blacklist (docs/design/03-api.md section 1.2) and system settings; ADMIN only.
 */
@Tag(name = "Admin: blacklist and settings")
@RestController
@RequestMapping("/api/v1/admin")
@RequireRole(Role.ADMIN)
public class AdminBlacklistController {

    private final BlacklistService blacklist;
    private final CampaignSettingsService settings;
    private final ParticipationDtoMapper mapper;

    public AdminBlacklistController(BlacklistService blacklist, CampaignSettingsService settings,
                                    ParticipationDtoMapper mapper) {
        this.blacklist = blacklist;
        this.settings = settings;
        this.mapper = mapper;
    }

    @Operation(summary = "Add or update a blacklist entry", description = "Effective within a minute.")
    @PostMapping("/blacklist")
    public ApiResponse<BlacklistResponse> add(AdminPrincipal admin, @Valid @RequestBody BlacklistRequest request) {
        return ApiResponse.ok(mapper.toResponse(blacklist.add(admin, request.type(), request.value(),
                request.reason(), request.expireAt())));
    }

    @DeleteMapping("/blacklist/{id}")
    public ApiResponse<Void> remove(AdminPrincipal admin, @PathVariable long id) {
        blacklist.remove(admin, id);
        return ApiResponse.ok();
    }

    @GetMapping("/blacklist")
    public ApiResponse<PageResult<BlacklistResponse>> search(@RequestParam(required = false) BlacklistType type,
                                                             @RequestParam(required = false) String value,
                                                             @RequestParam(required = false) Integer page,
                                                             @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(blacklist.search(type, value, PageQuery.of(page, size)).map(mapper::toResponse));
    }

    @Operation(summary = "System setting", description = "Keys: free_shipping_cost, participation_user_qps")
    @GetMapping("/campaign-settings/{key}")
    public ApiResponse<SettingView> setting(@PathVariable String key) {
        return ApiResponse.ok(settings.get(key));
    }

    @PutMapping("/campaign-settings/{key}")
    public ApiResponse<SettingView> updateSetting(AdminPrincipal admin, @PathVariable String key,
                                                  @Valid @RequestBody SettingRequest request) {
        return ApiResponse.ok(settings.put(admin, key, request.value()));
    }
}
