package com.example.marketing.common.audit;

import com.example.marketing.common.id.IdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Admin audit log writer and query API. Enabled with {@code mkt.audit.enabled=true} in services that have the
 * {@code audit_log} table.
 */
@AutoConfiguration
@ConditionalOnClass(SqlSessionTemplate.class)
@ConditionalOnProperty(prefix = "mkt.audit", name = "enabled", havingValue = "true")
public class AuditAutoConfiguration {

    @Bean
    public AuditLogMapper auditLogMapper(SqlSessionTemplate sqlSessionTemplate) {
        return sqlSessionTemplate.getMapper(AuditLogMapper.class);
    }

    @Bean
    public AuditLogWriter auditLogWriter(AuditLogMapper auditLogMapper, IdGenerator idGenerator,
                                         ObjectMapper objectMapper, Clock clock) {
        return new AuditLogWriter(auditLogMapper, idGenerator, objectMapper, clock);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    static class AuditWebConfiguration {

        @Bean
        public AuditLogController auditLogController(AuditLogMapper auditLogMapper, ObjectMapper objectMapper) {
            return new AuditLogController(auditLogMapper, objectMapper);
        }
    }
}
