package com.example.marketing.audience.infrastructure.persistence;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code user_tag_value}; exactly one value column is set, matching the tag type.
 */
@Getter
@Setter
public class UserTagValuePO {

    private Long id;
    private Long userId;
    private String tagCode;
    private String valueString;
    private BigDecimal valueNumber;
    private Boolean valueBool;
    private LocalDate valueDate;
    private Instant createdAt;
    private Instant updatedAt;

    /**
     * @return the typed value: String, BigDecimal (scale stripped), Boolean or LocalDate
     */
    public Object typedValue() {
        if (valueString != null) {
            return valueString;
        }
        if (valueNumber != null) {
            BigDecimal stripped = valueNumber.stripTrailingZeros();
            return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
        }
        if (valueBool != null) {
            return valueBool;
        }
        return valueDate;
    }
}
