package com.example.marketing.common.audit;

import java.util.List;
import org.apache.ibatis.annotations.Param;

/**
 * MyBatis mapper for {@code audit_log}; SQL in {@code resources/mapper/common/AuditLogMapper.xml}.
 */
public interface AuditLogMapper {

    int insert(AuditLog auditLog);

    List<AuditLog> search(@Param("q") AuditLogQuery query, @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("q") AuditLogQuery query);
}
