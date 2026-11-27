package com.example.marketing.common.security;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Guards {@code /api/v1/admin/**}: requires the gateway identity headers and checks {@link RequireRole}.
 * The resolved principal is stored as a request attribute for {@link AdminPrincipalArgumentResolver}.
 */
public class AdminAuthInterceptor implements HandlerInterceptor {

    static final String PRINCIPAL_ATTRIBUTE = AdminPrincipal.class.getName();
    private static final int MAX_ADMIN_ID_LENGTH = 64;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        AdminPrincipal principal = resolve(request);
        Role required = requiredRole(handlerMethod);
        if (!principal.role().includes(required)) {
            throw new BizException(CommonErrorCode.FORBIDDEN, "Requires role " + required);
        }
        request.setAttribute(PRINCIPAL_ATTRIBUTE, principal);
        return true;
    }

    static AdminPrincipal resolve(HttpServletRequest request) {
        String adminId = request.getHeader(IdentityHeaders.ADMIN_ID);
        Role role = Role.parse(request.getHeader(IdentityHeaders.ADMIN_ROLE));
        if (adminId == null || adminId.isBlank() || adminId.length() > MAX_ADMIN_ID_LENGTH || role == null) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED, "Missing or invalid admin identity");
        }
        return new AdminPrincipal(adminId.trim(), role);
    }

    private static Role requiredRole(HandlerMethod handlerMethod) {
        RequireRole onMethod = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), RequireRole.class);
        if (onMethod != null) {
            return onMethod.value();
        }
        RequireRole onType = AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), RequireRole.class);
        return onType != null ? onType.value() : Role.OPERATOR;
    }
}
