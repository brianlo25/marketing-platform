package com.example.marketing.reach.interfaces.web.admin;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import com.example.marketing.reach.application.SettingService;
import com.example.marketing.reach.domain.template.Channel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Global reach settings (docs/design/03-api.md section 3.3), ADMIN only.
 */
@Tag(name = "Admin: reach settings")
@RestController
@RequestMapping("/api/v1/admin/reach-settings")
@RequireRole(Role.ADMIN)
public class AdminSettingController {

    private final SettingService settings;

    public AdminSettingController(SettingService settings) {
        this.settings = settings;
    }

    @GetMapping("/frequency-cap")
    public ApiResponse<com.example.marketing.reach.domain.setting.FrequencyCap> frequencyCap() {
        return ApiResponse.ok(settings.frequencyCap());
    }

    @Operation(summary = "Daily caps per user", description = "global covers APP_PUSH + SMS + EMAIL; IN_APP has "
            + "its own cap. A channel cap cannot exceed the global cap (30030).")
    @PutMapping("/frequency-cap")
    public ApiResponse<com.example.marketing.reach.domain.setting.FrequencyCap> updateFrequencyCap(
            AdminPrincipal admin, @jakarta.validation.Valid @RequestBody
            com.example.marketing.reach.interfaces.dto.ReachDtos.FrequencyCapRequest request) {
        return ApiResponse.ok(settings.updateFrequencyCap(admin,
                new com.example.marketing.reach.domain.setting.FrequencyCap(request.global(), request.channels())));
    }

    @GetMapping("/quiet-hours")
    public ApiResponse<com.example.marketing.reach.domain.setting.QuietHours> quietHours() {
        return ApiResponse.ok(settings.quietHours());
    }

    @Operation(summary = "Quiet hours (Asia/Taipei, HH:mm)", description = "A start after the end wraps midnight.")
    @PutMapping("/quiet-hours")
    public ApiResponse<com.example.marketing.reach.domain.setting.QuietHours> updateQuietHours(
            AdminPrincipal admin, @jakarta.validation.Valid @RequestBody
            com.example.marketing.reach.interfaces.dto.ReachDtos.QuietHoursRequest request) {
        return ApiResponse.ok(settings.updateQuietHours(admin, com.example.marketing.reach.domain.setting.QuietHours
                .of(request.start(), request.end(), request.channels(), request.deferJitterMinutes())));
    }

    @GetMapping("/channel-rate-limit")
    public ApiResponse<Map<Channel, Integer>> channelRateLimit() {
        return ApiResponse.ok(settings.channelRateLimits().rates());
    }

    @Operation(summary = "Sends per second for each channel", description = "All four channels, 1-100000; "
            + "applied to every replica right away. 30030 when invalid.")
    @PutMapping("/channel-rate-limit")
    public ApiResponse<Map<Channel, Integer>> updateChannelRateLimit(AdminPrincipal admin,
                                                                     @RequestBody Map<Channel, Integer> rates) {
        return ApiResponse.ok(settings.updateChannelRateLimits(admin, rates).rates());
    }
}
