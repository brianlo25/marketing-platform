package com.example.marketing.reach.domain.template;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * {@code {{variable}}} syntax (docs/design/03-api.md section 3.1): names match
 * {@code ^[a-zA-Z][a-zA-Z0-9_]{0,31}$}, blanks inside the braces are ignored, no expressions. A lone {@code }}} is
 * plain text; an unclosed {@code {{} is an error.
 */
public final class TemplateText {

    public static final Pattern NAME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{0,31}$");
    private static final String OPEN = "{{";
    private static final String CLOSE = "}}";

    private TemplateText() {
    }

    /**
     * Variable names in order of first use.
     *
     * @throws TemplateSyntaxException for an unclosed placeholder or an invalid name
     */
    public static Set<String> variables(String text) {
        Set<String> names = new LinkedHashSet<>();
        scan(text, names::add, null);
        return names;
    }

    /**
     * Replaces every placeholder with its value; names without a value are left in place and reported.
     */
    public static Rendered render(String text, Map<String, String> values) {
        if (text == null) {
            return new Rendered(null, Set.of());
        }
        Set<String> missing = new LinkedHashSet<>();
        StringBuilder out = new StringBuilder(text.length() + 32);
        scan(text, name -> {
            String value = values.get(name);
            if (value == null) {
                missing.add(name);
            }
        }, new Appender(out, values));
        return new Rendered(out.toString(), missing);
    }

    private static void scan(String text, java.util.function.Consumer<String> onName, Appender appender) {
        if (text == null) {
            return;
        }
        int from = 0;
        while (true) {
            int open = text.indexOf(OPEN, from);
            if (open < 0) {
                if (appender != null) {
                    appender.text(text, from, text.length());
                }
                return;
            }
            int close = text.indexOf(CLOSE, open + OPEN.length());
            if (close < 0) {
                throw new TemplateSyntaxException("Unclosed placeholder at position " + open);
            }
            String name = text.substring(open + OPEN.length(), close).trim();
            if (!NAME.matcher(name).matches()) {
                throw new TemplateSyntaxException("Invalid variable name '" + name + "'");
            }
            onName.accept(name);
            if (appender != null) {
                appender.text(text, from, open);
                appender.variable(name, text.substring(open, close + CLOSE.length()));
            }
            from = close + CLOSE.length();
        }
    }

    /**
     * @param text    rendered text ({@code null} when the input was {@code null})
     * @param missing names without a value
     */
    public record Rendered(String text, Set<String> missing) {

        public boolean complete() {
            return missing.isEmpty();
        }
    }

    private record Appender(StringBuilder out, Map<String, String> values) {

        void text(String text, int from, int to) {
            out.append(text, from, to);
        }

        void variable(String name, String placeholder) {
            String value = values.get(name);
            out.append(value == null ? placeholder : value);
        }
    }
}
