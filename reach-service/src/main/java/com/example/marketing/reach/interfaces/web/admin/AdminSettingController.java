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
