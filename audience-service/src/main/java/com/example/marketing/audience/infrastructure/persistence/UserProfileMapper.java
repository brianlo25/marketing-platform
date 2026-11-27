package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.profile.MemberLevel;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * SQL in {@code resources/mapper/UserProfileMapper.xml}.
 */
@Mapper
public interface UserProfileMapper {

    UserProfilePO findById(@Param("userId") long userId);

    int upsertRegistered(UserProfilePO profile);

    int applyChanges(@Param("userId") long userId, @Param("memberLevel") MemberLevel memberLevel,
                     @Param("gender") String gender, @Param("birthDate") LocalDate birthDate,
                     @Param("city") String city, @Param("sourceUpdatedAt") Instant sourceUpdatedAt,
                     @Param("now") Instant now);

    int recordPaidOrder(@Param("userId") long userId, @Param("paidAt") Instant paidAt, @Param("now") Instant now);

    List<UserProfilePO> findByIds(@Param("userIds") Collection<Long> userIds);

    List<UserProfilePO> findPage(@Param("afterUserId") long afterUserId, @Param("limit") int limit,
                                 @Param("sampleModulo") Integer sampleModulo);

    int count();
}
