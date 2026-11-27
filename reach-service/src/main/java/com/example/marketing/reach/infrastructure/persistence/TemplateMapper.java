package com.example.marketing.reach.infrastructure.persistence;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/TemplateMapper.xml}.
 */
@Mapper
public interface TemplateMapper {

    int insert(TemplatePO template);

    int update(@Param("t") TemplatePO template, @Param("expectedVersion") int expectedVersion);

    int markDeleted(@Param("id") long id, @Param("expectedVersion") int expectedVersion, @Param("now") Instant now);

    TemplatePO findById(@Param("id") long id);

    List<TemplatePO> search(@Param("channel") Channel channel, @Param("keyword") String keyword,
                            @Param("offset") int offset, @Param("limit") int limit);

    int count(@Param("channel") Channel channel, @Param("keyword") String keyword);
}
