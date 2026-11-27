package com.example.marketing.audience.domain.tag;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Optional;

/**
 * Converts raw values (from JSON: String, Number, Boolean) to the typed value of a tag:
 * STRING/ENUM → {@link String}, NUMBER → {@link BigDecimal}, BOOLEAN → {@link Boolean}, DATE →
 * {@link LocalDate} ({@code yyyy-MM-dd}).
 */
public final class TagValues {

    public static final int MAX_STRING_LENGTH = 255;

    private TagValues() {
    }

    /**
     * @return the typed value, or empty when {@code raw} does not fit {@code tag}
     */
    public static Optional<Object> convert(TagDefinition tag, Object raw) {
        if (raw == null) {
            return Optional.empty();
        }
        return switch (tag.dataType()) {
            case STRING -> raw instanceof String s && !s.isEmpty() && s.length() <= MAX_STRING_LENGTH
                    ? Optional.of(s) : Optional.empty();
            case ENUM -> raw instanceof String s && tag.enumIndex(s) >= 0 ? Optional.of(s) : Optional.empty();
            case NUMBER -> number(raw).map(n -> n);
            case BOOLEAN -> raw instanceof Boolean b ? Optional.of(b) : Optional.empty();
            case DATE -> date(raw).map(d -> d);
        };
    }

    public static Optional<BigDecimal> number(Object raw) {
        try {
            if (raw instanceof BigDecimal d) {
                return Optional.of(d);
            }
            if (raw instanceof Number n) {
                return Optional.of(new BigDecimal(n.toString()));
            }
            if (raw instanceof String s && !s.isBlank()) {
                return Optional.of(new BigDecimal(s.trim()));
            }
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return Optional.empty();
    }

    public static Optional<LocalDate> date(Object raw) {
        if (raw instanceof LocalDate d) {
            return Optional.of(d);
        }
        if (raw instanceof String s) {
            try {
                return Optional.of(LocalDate.parse(s));
            } catch (DateTimeParseException e) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }
}
