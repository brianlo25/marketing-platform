package com.example.marketing.common.es;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Index naming (docs/design/06-es-index.md section 0.2): {@code <alias>_v<version>} for the first index of a
 * mapping version and {@code <alias>_v<version>_<yyyyMMddHHmmss>} for rebuilds.
 */
public final class EsIndexNames {

    public static final Pattern ALIAS = Pattern.compile("^mkt_[a-z][a-z0-9_]{1,40}$");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);

    private EsIndexNames() {
    }

    public static String physical(String alias, int version) {
        return alias + "_v" + version;
    }

    public static String rebuild(String alias, int version, Instant now) {
        return physical(alias, version) + "_" + STAMP.format(now);
    }

    public static String rebuildAlias(String alias) {
        return alias + "_rebuild";
    }

    /**
     * Mapping version of an index of {@code alias}, or empty if the name does not belong to it.
     */
    public static OptionalInt versionOf(String alias, String index) {
        Matcher matcher = Pattern.compile("^" + Pattern.quote(alias) + "_v(\\d+)(?:_\\d{14})?$").matcher(index);
        return matcher.matches() ? OptionalInt.of(Integer.parseInt(matcher.group(1))) : OptionalInt.empty();
    }
}
