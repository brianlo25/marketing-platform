package com.example.marketing.mock.user;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/MockUserMapper.xml}.
 */
@Mapper
public interface MockUserMapper {

    /**
     * Batch insert; callers keep batches at most {@link MockUserService#BATCH} rows.
     */
    int insertBatch(@Param("users") List<MockUser> users);

    MockUser findById(@Param("id") long id);

    int update(MockUser user);

    /**
     * Users with id greater than {@code afterId}, ascending.
     */
    List<MockUser> findPage(@Param("afterId") long afterId, @Param("limit") int limit);

    List<MockUser> findByIds(@Param("ids") java.util.Collection<Long> ids);
}
