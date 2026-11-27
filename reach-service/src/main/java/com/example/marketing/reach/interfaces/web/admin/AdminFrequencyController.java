package com.example.marketing.reach.interfaces.web.admin;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.security.RequireRole;
import com.example.marketing.common.security.Role;
import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.application.SettingService;
import com.example.marketing.reach.domain.port.FrequencyLimiter;
import com.example.marketing.reach.domain.setting.FrequencyCap;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Frequency audit (docs/design/03-api.md section 3.3): what a user has been sent on a business day against the
 * caps.
 */
@Tag(name = "Admin: frequency audit")
@RestController
@RequestMapping("/api/v1/admin/frequency")
@RequireRole(Role.ADMIN)
public class AdminFrequencyController {

    private final FrequencyLimiter frequency;
    private final SettingService settings;
    private final Clock clock;

    public AdminFrequencyController(FrequencyLimiter frequency, SettingService settings, Clock clock) {
        this.frequency = frequency;
        this.settings = settings;
        this.clock = clock;
    }

    @Operation(summary = "Counts of a user on a business day (default today, Asia/Taipei) and the caps")
    @GetMapping("/users/{userId}")
    public ApiResponse<Audit> user(@PathVariable long userId, @RequestParam(required = false) LocalDate date) {
        LocalDate day = date == null ? BusinessClock.bizDate(clock.instant()) : date;
        return ApiResponse.ok(new Audit(userId, day, frequency.counts(userId, day), settings.frequencyCap()));
    }

    public record Audit(Long userId, LocalDate date, Map<String, Integer> counts, FrequencyCap caps) {
    }
}
