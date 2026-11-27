package com.example.marketing.audience.domain.audience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AudienceDomainTest {

    private static final Instant NOW = Instant.parse("2026-11-11T02:00:00Z");

    private static AudienceErrorCode code(Throwable e) {
        return (AudienceErrorCode) ((BizException) e).getErrorCode();
    }

    @Test
    void ruleChangesMoveTheVersionPointerForward() {
        Audience audience = Audience.create(1L, "金卡台北", null, AudienceType.DYNAMIC, "op-1", NOW);
        assertThat(audience.getCurrentVersion()).isEqualTo(1);
        Audience v3 = audience.nextVersion(NOW).nextVersion(NOW);
        assertThat(v3.getCurrentVersion()).isEqualTo(3);
        assertThat(audience.getCurrentVersion()).as("immutable").isEqualTo(1);
    }

    @Test
    void importedAudiencesHaveNoRules() {
        Audience imported = Audience.imported(2L, "名單", null, "op-1", NOW);
        assertThat(imported.getType()).isEqualTo(AudienceType.STATIC);
        assertThat(imported.getCurrentVersion()).isNull();
        assertThatThrownBy(() -> imported.nextVersion(NOW))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AudienceErrorCode.AUDIENCE_TYPE_MISMATCH));
    }

    @Test
    void disabledAudiencesCannotBeSelectedByNewReferences() {
        Audience disabled = Audience.create(3L, "x", null, AudienceType.STATIC, "op-1", NOW).disable(NOW);
        assertThatThrownBy(disabled::requireSelectable)
                .satisfies(e -> assertThat(code(e)).isEqualTo(AudienceErrorCode.AUDIENCE_DISABLED));
        disabled.enable(NOW).requireSelectable();
    }

    @Test
    void userIdListSkipsHeaderBlanksAndDuplicates() {
        assertThat(UserIdList.parse("﻿userId\r\n1001\n\n1002\r\n1001\n  1003  \n"))
                .containsExactly(1001L, 1002L, 1003L);
    }

    @Test
    void userIdListReportsInvalidLines() {
        assertThatThrownBy(() -> UserIdList.parse("1001\nabc\n-5\n1002"))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(AudienceErrorCode.IMPORT_FILE_INVALID);
                    assertThat(e.getData()).asList().extracting(v -> ((FieldViolation) v).field())
                            .containsExactly("line 2", "line 3");
                });
        assertThatThrownBy(() -> UserIdList.parse("userId\n\n"))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AudienceErrorCode.IMPORT_FILE_INVALID));
    }

    @Test
    void userIdListIsLimitedTo100000Lines() {
        StringBuilder csv = new StringBuilder();
        for (int i = 1; i <= UserIdList.MAX_LINES + 1; i++) {
            csv.append(i).append('\n');
        }
        assertThatThrownBy(() -> UserIdList.parse(csv.toString()))
                .satisfies(e -> assertThat(code(e)).isEqualTo(AudienceErrorCode.BATCH_SIZE_EXCEEDED));
    }
}
