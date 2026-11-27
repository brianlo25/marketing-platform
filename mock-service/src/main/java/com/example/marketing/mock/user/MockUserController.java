package com.example.marketing.mock.user;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.util.MaskUtils;
import com.example.marketing.mock.user.MockUserService.GenerateCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo / test operations on the simulated member system ({@code /mock/v1/**}, local only;
 * docs/design/03-api.md section 5).
 */
@Tag(name = "Mock: users")
@RestController
@RequestMapping("/mock/v1/users")
public class MockUserController {

    private final MockUserService users;

    public MockUserController(MockUserService users) {
        this.users = users;
    }

    @Operation(summary = "Generate members and emit USER_REGISTERED")
    @PostMapping("/generate")
    public ApiResponse<GenerateResponse> generate(@Valid @RequestBody GenerateRequest request) {
        List<Long> ids = users.generate(new GenerateCommand(request.count(), request.seed(), request.memberLevel(),
                request.city(), request.registeredDaysAgo(), request.registeredWithinDays()));
        return ApiResponse.ok(new GenerateResponse(ids.size(), ids.size() <= 100 ? ids : ids.subList(0, 100)));
    }

    @GetMapping("/{userId}")
    public ApiResponse<UserView> get(@PathVariable long userId) {
        return ApiResponse.ok(UserView.of(users.get(userId)));
    }

    @Operation(summary = "Change profile attributes and emit USER_PROFILE_UPDATED")
    @PatchMapping("/{userId}")
    public ApiResponse<UserView> update(@PathVariable long userId, @Valid @RequestBody UpdateRequest request) {
        return ApiResponse.ok(UserView.of(users.update(userId, request.memberLevel(), request.gender(),
                request.birthDate(), request.city())));
    }

    public record GenerateRequest(
            @Min(1) @Max(MockUserService.MAX_GENERATE) int count,
            Long seed,
            @Pattern(regexp = "NORMAL|SILVER|GOLD|PLATINUM") String memberLevel,
            String city,
            @Min(0) @Max(3650) Integer registeredDaysAgo,
            @Min(1) @Max(3650) Integer registeredWithinDays) {
    }

    /**
     * @param sampleUserIds at most the first 100 ids
     */
    public record GenerateResponse(int generated, List<Long> sampleUserIds) {
    }

    public record UpdateRequest(
            @Pattern(regexp = "NORMAL|SILVER|GOLD|PLATINUM") String memberLevel,
            @Pattern(regexp = "[MFU]") String gender,
            LocalDate birthDate,
            String city) {
    }

    /**
     * Profile view; contact details are masked (PRD 7.4.3).
     */
    public record UserView(Long id, String nickname, String phone, String email, String memberLevel, String gender,
                           LocalDate birthDate, String city, Instant registerAt) {

        static UserView of(MockUser u) {
            return new UserView(u.getId(), u.getNickname(), MaskUtils.phone(u.getPhone()),
                    MaskUtils.email(u.getEmail()), u.getMemberLevel(), u.getGender(), u.getBirthDate(), u.getCity(),
                    u.getRegisterAt());
        }
    }
}
