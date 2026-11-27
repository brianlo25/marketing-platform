package com.example.marketing.audience.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/TagMapper.xml}.
 */
@Mapper
public interface TagMapper {

    List<TagDefinitionPO> findAll();

    TagDefinitionPO findByCode(@Param("code") String code);

    int insert(TagDefinitionPO tag);

    int update(TagDefinitionPO tag);

    /**
     * Batch upsert on {@code uk_user_tag}; callers keep batches at most 1,000 rows.
     */
    int upsertValues(@Param("values") List<UserTagValuePO> values);

    int deleteValues(@Param("tagCode") String tagCode, @Param("userIds") Collection<Long> userIds);

    /** Every custom tag value of the users (read-model documents). */
    List<UserTagValuePO> findAllValues(@Param("userIds") Collection<Long> userIds);

    List<UserTagValuePO> findValues(@Param("userIds") Collection<Long> userIds,
                                    @Param("tagCodes") Collection<String> tagCodes);

    List<UserTagValuePO> findValuesOfUser(@Param("userId") long userId);
}
