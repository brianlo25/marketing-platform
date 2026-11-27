package com.example.marketing.common.web;

import com.example.marketing.common.security.AdminAuthInterceptor;
import com.example.marketing.common.security.AdminPrincipal;
import com.example.marketing.common.security.AdminPrincipalArgumentResolver;
import com.example.marketing.common.security.UserPrincipal;
import com.example.marketing.common.security.UserPrincipalArgumentResolver;
import jakarta.validation.ConstraintViolation;
import java.util.List;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.DispatcherServlet;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Servlet web support shared by the business services. Not active in the reactive gateway.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({DispatcherServlet.class, ConstraintViolation.class})
public class MarketingWebAutoConfiguration {

    public static final String ADMIN_PATH_PATTERN = "/api/v1/admin/**";

    @Bean
    @ConditionalOnMissingBean
    public GlobalExceptionHandler globalExceptionHandler() {
        return new GlobalExceptionHandler();
    }

    @Bean
    public WebMvcConfigurer adminIdentityWebMvcConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new AdminAuthInterceptor()).addPathPatterns(ADMIN_PATH_PATTERN);
            }

            @Override
            public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                resolvers.add(new AdminPrincipalArgumentResolver());
                resolvers.add(new UserPrincipalArgumentResolver());
            }
        };
    }

    /**
     * Keeps the injected principals out of the generated OpenAPI parameters.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.springdoc.core.utils.SpringDocUtils")
    static class SpringDocSupport {

        SpringDocSupport() {
            SpringDocUtils.getConfig().addRequestWrapperToIgnore(AdminPrincipal.class, UserPrincipal.class);
        }
    }
}
