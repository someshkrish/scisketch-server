package com.scisketch.render.mcp.lint;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns an issue's message key and params into text with a locale bundle's template ({{param}} placeholders, like the client's {@code t()}). */
public final class LintMessages {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*(\\w+)\\s*}}");

    private LintMessages() {
    }

    public static String render(String template, Map<String, Object> params) {
        if (template == null) return null;
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Object v = params.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(v == null ? m.group() : text(v)));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** 12.0 reads as "12", like the client. */
    private static String text(Object v) {
        if (v instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15) return Long.toString(d.longValue());
        return String.valueOf(v);
    }

    public static String message(SlideLint.Issue issue, Map<String, String> bundle) {
        return render(bundle.getOrDefault(issue.key(), issue.key()), issue.params());
    }

    public static String advice(SlideLint.Issue issue, Map<String, String> bundle) {
        return issue.adviceKey() == null ? null : render(bundle.getOrDefault(issue.adviceKey(), issue.adviceKey()), issue.params());
    }
}
