package com.example.marketing.audience.support;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Writes test users straight into the audience tables (the copy of upstream data), so snapshot and matching
 * tests control exactly who should match.
 */
public final class TestUsers {

    /** Each test class gets its own user id range, so rules never see other tests' users by accident. */
    private static final AtomicLong NEXT_RANGE = new AtomicLong(1L << 40);
    private static final long RANGE_SIZE = 1L << 24;

    private TestUsers() {
    }

    /**
     * @return first id of a fresh range of 16 million ids
     */
    public static long newRange() {
        return NEXT_RANGE.getAndAdd(RANGE_SIZE);
    }

    public record Profile(long userId, String memberLevel, String city, LocalDate birthDate, Instant registerAt,
                          int totalOrderCount) {
    }

    public static void insertProfiles(JdbcTemplate jdbc, List<Profile> profiles) {
        Timestamp now = Timestamp.from(Instant.now());
        List<Object[]> rows = new ArrayList<>();
        for (Profile p : profiles) {
            rows.add(new Object[]{p.userId(), p.memberLevel(), "U", p.birthDate() == null ? null
                    : Date.valueOf(p.birthDate()), p.city(), Timestamp.from(p.registerAt()), p.totalOrderCount(),
                    now, now, now});
        }
        for (int from = 0; from < rows.size(); from += 1000) {
            jdbc.batchUpdate("INSERT INTO user_profile (user_id, member_level, gender, birth_date, city, register_at, "
                            + "total_order_count, source_updated_at, created_at, updated_at, version) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)",
                    rows.subList(from, Math.min(rows.size(), from + 1000)));
        }
    }

    public static void insertBehavior(JdbcTemplate jdbc, long userId, String eventType, LocalDate bizDate, int count,
                                      String amount) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO user_behavior_daily (id, user_id, event_type, biz_date, event_count, amount_sum, "
                        + "created_at, updated_at, version) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0)",
                userId ^ (eventType.hashCode() * 31L + bizDate.toEpochDay()), userId, eventType, Date.valueOf(bizDate),
                count, amount == null ? "0" : amount, now, now);
    }
}
