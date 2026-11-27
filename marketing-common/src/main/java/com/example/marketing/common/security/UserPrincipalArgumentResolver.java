package com.example.marketing.common.security;

import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

/**
 * Supplies {@link UserPrincipal} controller parameters from {@code X-User-Id}, {@code X-Device-Id} and
 * {@code X-Client-Ip}.
 */
public class UserPrincipalArgumentResolver implements HandlerMethodArgumentResolver {

    private static final int MAX_HEADER_LENGTH = 64;

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return UserPrincipal.class.equals(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        HttpServletRequest request = webRequest.getNativeRequest(HttpServletRequest.class);
        return resolve(request);
    }

    static UserPrincipal resolve(HttpServletRequest request) {
        String userId = request.getHeader(IdentityHeaders.USER_ID);
        long id;
        try {
            id = Long.parseLong(userId == null ? "" : userId.trim());
        } catch (NumberFormatException e) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED, "Missing or invalid user identity");
        }
        if (id <= 0) {
            throw new BizException(CommonErrorCode.UNAUTHORIZED, "Missing or invalid user identity");
        }
        return new UserPrincipal(id, limited(request.getHeader(IdentityHeaders.DEVICE_ID)),
                limited(request.getHeader(IdentityHeaders.CLIENT_IP)));
    }

    private static String limited(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > MAX_HEADER_LENGTH ? trimmed.substring(0, MAX_HEADER_LENGTH) : trimmed;
    }
}
