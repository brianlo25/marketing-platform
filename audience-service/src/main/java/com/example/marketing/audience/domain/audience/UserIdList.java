package com.example.marketing.audience.domain.audience;

import com.example.marketing.audience.domain.AudienceErrorCode;
import com.example.marketing.common.error.BizException;
import com.example.marketing.common.error.FieldViolation;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Parses an uploaded user id list (PRD AUD-010): one positive user id per line; blank lines are skipped, an
 * optional first line {@code userId} is a header, duplicates are kept once.
 */
public final class UserIdList {

    public static final int MAX_LINES = 100_000;
    static final int MAX_REPORTED_ERRORS = 20;

    private UserIdList() {
    }

    /**
     * @throws BizException {@code IMPORT_FILE_INVALID} with up to 20 line errors, or {@code BATCH_SIZE_EXCEEDED}
     */
    public static Set<Long> parse(String content) {
        if (content == null || content.isBlank()) {
            throw new BizException(AudienceErrorCode.IMPORT_FILE_INVALID, "File is empty");
        }
        String[] lines = content.split("\\r?\\n", -1);
        Set<Long> ids = new LinkedHashSet<>();
        List<FieldViolation> errors = new ArrayList<>();
        int dataLines = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (i == 0 && !line.isEmpty() && line.charAt(0) == '﻿') {
                line = line.substring(1).strip();
            }
            if (line.isEmpty() || (i == 0 && line.equalsIgnoreCase("userId"))) {
                continue;
            }
            if (++dataLines > MAX_LINES) {
                throw new BizException(AudienceErrorCode.BATCH_SIZE_EXCEEDED, "At most " + MAX_LINES + " user ids");
            }
            try {
                long id = Long.parseLong(line);
                if (id <= 0) {
                    throw new NumberFormatException();
                }
                ids.add(id);
            } catch (NumberFormatException e) {
                if (errors.size() < MAX_REPORTED_ERRORS) {
                    errors.add(new FieldViolation("line " + (i + 1), "not a positive user id"));
                }
            }
        }
        if (!errors.isEmpty()) {
            throw new BizException(AudienceErrorCode.IMPORT_FILE_INVALID, "File has invalid lines", errors);
        }
        if (ids.isEmpty()) {
            throw new BizException(AudienceErrorCode.IMPORT_FILE_INVALID, "File has no user ids");
        }
        return ids;
    }
}
