package com.example.marketing.audience.infrastructure.persistence;

import com.example.marketing.audience.domain.profile.MemberLevel;
import com.example.marketing.audience.domain.profile.UserProfile;
import com.example.marketing.audience.domain.profile.UserProfileRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/**
 * MyBatis implementation of {@link UserProfileRepository}.
 */
@Repository
public class MyBatisUserProfileRepository implements UserProfileRepository {

    private final UserProfileMapper mapper;

    public MyBatisUserProfileRepository(UserProfileMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public Optional<UserProfile> findById(long userId) {
        UserProfilePO po = mapper.findById(userId);
        return po == null ? Optional.empty() : Optional.of(new UserProfile(po.getUserId(), po.getMemberLevel(),
                po.getGender(), po.getBirthDate(), po.getCity(), po.getRegisterAt(), po.getTotalOrderCount(),
                po.getSourceUpdatedAt()));
    }

    @Override
    public boolean upsertRegistered(UserProfile profile, Instant now) {
        UserProfilePO po = new UserProfilePO();
        po.setUserId(profile.userId());
        po.setMemberLevel(profile.memberLevel());
        po.setGender(profile.gender());
        po.setBirthDate(profile.birthDate());
        po.setCity(profile.city());
        po.setRegisterAt(profile.registerAt());
        po.setSourceUpdatedAt(profile.sourceUpdatedAt());
        po.setCreatedAt(now);
        po.setUpdatedAt(now);
        // MySQL: 1 = inserted, 2 = updated, 0 = unchanged (older event)
        return mapper.upsertRegistered(po) > 0;
    }

    @Override
    public boolean applyChanges(long userId, MemberLevel memberLevel, String gender, LocalDate birthDate,
                                String city, Instant sourceUpdatedAt, Instant now) {
        return mapper.applyChanges(userId, memberLevel, gender, birthDate, city, sourceUpdatedAt, now) == 1;
    }
}
