package com.example.marketing.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.marketing.common.api.ApiResponse;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.web.GlobalExceptionHandler;
import com.example.marketing.common.web.MarketingWebAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

class AdminAuthInterceptorTest {

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminController(), new InternalController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addMappedInterceptors(new String[] {MarketingWebAutoConfiguration.ADMIN_PATH_PATTERN},
                        new AdminAuthInterceptor())
                .setCustomArgumentResolvers(new AdminPrincipalArgumentResolver())
                .build();
    }

    @Test
    void roleHierarchyIncludesLowerRoles() {
        assertThat(Role.ADMIN.includes(Role.APPROVER)).isTrue();
        assertThat(Role.ADMIN.includes(Role.OPERATOR)).isTrue();
        assertThat(Role.APPROVER.includes(Role.OPERATOR)).isTrue();
        assertThat(Role.APPROVER.includes(Role.ADMIN)).isFalse();
        assertThat(Role.OPERATOR.includes(Role.APPROVER)).isFalse();
        assertThat(Role.parse("SUPERUSER")).isNull();
        assertThat(Role.parse(null)).isNull();
    }

    @Test
    void missingIdentityIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/admin/things"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(CommonErrorCode.UNAUTHORIZED.code()));
    }

    @Test
    void unknownRoleIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/admin/things")
                        .header(IdentityHeaders.ADMIN_ID, "alice")
                        .header(IdentityHeaders.ADMIN_ROLE, "ROOT"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void principalIsInjected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/things")
                        .header(IdentityHeaders.ADMIN_ID, "alice")
                        .header(IdentityHeaders.ADMIN_ROLE, "OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").value("alice:OPERATOR"));
    }

    @ParameterizedTest
    @CsvSource({"OPERATOR,403", "APPROVER,200", "ADMIN,200"})
    void methodAnnotationSetsMinimumRole(String role, int expectedStatus) throws Exception {
        mockMvc.perform(post("/api/v1/admin/things/approve")
                        .header(IdentityHeaders.ADMIN_ID, "bob")
                        .header(IdentityHeaders.ADMIN_ROLE, role))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void insufficientRoleUsesForbiddenCode() throws Exception {
        mockMvc.perform(post("/api/v1/admin/things/approve")
                        .header(IdentityHeaders.ADMIN_ID, "bob")
                        .header(IdentityHeaders.ADMIN_ROLE, "OPERATOR"))
                .andExpect(jsonPath("$.code").value(CommonErrorCode.FORBIDDEN.code()));
    }

    @Test
    void nonAdminPathsAreNotGuarded() throws Exception {
        mockMvc.perform(get("/internal/v1/things"))
                .andExpect(status().isOk());
    }

    @RestController
    @RequestMapping("/api/v1/admin/things")
    static class AdminController {

        @GetMapping
        ApiResponse<String> list(AdminPrincipal admin) {
            return ApiResponse.ok(admin.adminId() + ":" + admin.role());
        }

        @RequireRole(Role.APPROVER)
        @PostMapping("/approve")
        ApiResponse<Void> approve(AdminPrincipal admin) {
            return ApiResponse.ok();
        }
    }

    @RestController
    @RequestMapping("/internal/v1/things")
    static class InternalController {

        @GetMapping
        ApiResponse<Void> list() {
            return ApiResponse.ok();
        }
    }
}
