package com.example.marketing.mock.user;

import com.example.marketing.api.user.UserEventTypes;
import com.example.marketing.api.user.UserProfileEvent;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.CommonErrorCode;
import com.example.marketing.common.id.IdGenerator;
import com.example.marketing.mock.support.UserEventPublisher;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.springframework.stereotype.Service;

/**
 * Simulated member system (PRD PLT-011): generates members, changes profiles and emits the matching
 * {@code USER_REGISTERED} / {@code USER_PROFILE_UPDATED} events. Contact details are fake.
 */
@Service
public class MockUserService {

    static final int BATCH = 500;
    public static final int MAX_GENERATE = 10_000;
    private static final String[] LEVELS = {"NORMAL", "SILVER", "GOLD", "PLATINUM"};
    private static final int[] LEVEL_WEIGHTS = {60, 25, 10, 5};
    private static final String[] CITIES = {"台北市", "新北市", "桃園市", "台中市", "台南市", "高雄市"};
    private static final String[] GENDERS = {"M", "F", "U"};

    private final MockUserMapper mapper;
    private final UserEventPublisher events;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public MockUserService(MockUserMapper mapper, UserEventPublisher events, IdGenerator idGenerator, Clock clock) {
        this.mapper = mapper;
        this.events = events;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    /**
     * Generates members; fixed attributes override the random distribution (useful for demos and tests).
     *
     * @return the generated user ids
     */
    public List<Long> generate(GenerateCommand command) {
        if (command.count() < 1 || command.count() > MAX_GENERATE) {
            throw new BizException(CommonErrorCode.BAD_REQUEST, "count must be between 1 and " + MAX_GENERATE);
        }
        Random random = command.seed() == null ? new Random() : new Random(command.seed());
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        List<Long> ids = new ArrayList<>();
        for (int from = 0; from < command.count(); from += BATCH) {
            List<MockUser> batch = new ArrayList<>();
            for (int i = from; i < Math.min(command.count(), from + BATCH); i++) {
                batch.add(randomUser(random, command, now));
            }
            mapper.insertBatch(batch);
            events.publishAll(UserEventTypes.USER_REGISTERED, batch.stream().map(MockUserService::registered).toList(),
                    now);
            batch.forEach(u -> ids.add(u.getId()));
        }
        return ids;
    }

    public MockUser get(long id) {
        MockUser user = mapper.findById(id);
        if (user == null) {
            throw new BizException(CommonErrorCode.NOT_FOUND, "User " + id + " not found");
        }
        return user;
    }

    /**
     * Changes profile attributes and emits {@code USER_PROFILE_UPDATED} with only the changed fields.
     */
    public MockUser update(long id, String memberLevel, String gender, LocalDate birthDate, String city) {
        MockUser user = get(id);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        String level = memberLevel != null && !memberLevel.equals(user.getMemberLevel()) ? memberLevel : null;
        String newGender = gender != null && !gender.equals(user.getGender()) ? gender : null;
        LocalDate birth = birthDate != null && !birthDate.equals(user.getBirthDate()) ? birthDate : null;
        String newCity = city != null && !city.equals(user.getCity()) ? city : null;
        if (level != null) {
            user.setMemberLevel(level);
        }
        if (newGender != null) {
            user.setGender(newGender);
        }
        if (birth != null) {
            user.setBirthDate(birth);
        }
        if (newCity != null) {
            user.setCity(newCity);
        }
        user.setUpdatedAt(now);
        mapper.update(user);
        events.publish(UserEventTypes.USER_PROFILE_UPDATED,
                new UserProfileEvent(id, null, level, newGender, birth, newCity, now), now);
        return get(id);
    }

    private MockUser randomUser(Random random, GenerateCommand command, Instant now) {
        long id = idGenerator.nextId();
        MockUser user = new MockUser();
        user.setId(id);
        user.setNickname("user" + Long.toString(id, 36).substring(Math.max(0, Long.toString(id, 36).length() - 6)));
        user.setPhone(String.format("09%08d", random.nextInt(100_000_000)));
        user.setEmail("user" + id + "@example.com");
        user.setPushToken("push-" + Long.toHexString(random.nextLong()));
        user.setMemberLevel(command.memberLevel() != null ? command.memberLevel() : weightedLevel(random));
        user.setGender(GENDERS[random.nextInt(GENDERS.length)]);
        user.setBirthDate(LocalDate.of(1966 + random.nextInt(40), 1 + random.nextInt(12), 1 + random.nextInt(28)));
        user.setCity(command.city() != null ? command.city() : CITIES[random.nextInt(CITIES.length)]);
        long daysAgo = command.registeredDaysAgo() != null ? command.registeredDaysAgo()
                : random.nextInt(command.registeredWithinDays() == null ? 365 : command.registeredWithinDays());
        user.setRegisterAt(now.minus(Duration.ofDays(daysAgo)).minusSeconds(random.nextInt(3600)));
        user.setMarketingConsentSms(random.nextInt(10) < 8);
        user.setMarketingConsentEmail(random.nextInt(10) < 9);
        user.setCreatedAt(now);
        user.setUpdatedAt(now);
        return user;
    }

    private static String weightedLevel(Random random) {
        int roll = random.nextInt(100);
        int cumulative = 0;
        for (int i = 0; i < LEVELS.length; i++) {
            cumulative += LEVEL_WEIGHTS[i];
            if (roll < cumulative) {
                return LEVELS[i];
            }
        }
        return LEVELS[0];
    }

    private static UserProfileEvent registered(MockUser user) {
        return new UserProfileEvent(user.getId(), user.getRegisterAt(), user.getMemberLevel(), user.getGender(),
                user.getBirthDate(), user.getCity(), user.getUpdatedAt());
    }

    /**
     * @param memberLevel         fixed level, or {@code null} for the weighted random distribution
     * @param registeredDaysAgo   fixed registration age in days, or {@code null}
     * @param registeredWithinDays random registration within this many days (default 365)
     */
    public record GenerateCommand(int count, Long seed, String memberLevel, String city, Integer registeredDaysAgo,
                                  Integer registeredWithinDays) {
    }
}
