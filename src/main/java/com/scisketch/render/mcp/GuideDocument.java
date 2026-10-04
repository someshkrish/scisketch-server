package com.scisketch.render.mcp;

import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An agent guide shipped as one markdown file (see {@link PosterGuideMcpTools}, {@link GraphGuideMcpTools}), split on its
 * {@code ## <n>. Title} headings so a model can fetch one part. The first line carries the version, {@code (v1.2)}.
 * Loading fails fast (startup error) if the file is missing, empty, has no sections, or is too long to return in one tool result.
 */
final class GuideDocument {
    private static final Pattern HEADING = Pattern.compile("^## (\\d+b?)\\. (.+)$");
    private static final Pattern VERSION = Pattern.compile("\\(v(\\d+(?:\\.\\d+)*)\\)");

    record Section(String id, String title, String text) {
    }

    private final String full;
    private final String version;
    private final Map<String, Section> sections;

    /** @param ids heading number in the file ("0", "4b", ...) to the stable id callers pass as {@code section} */
    GuideDocument(String resource, Map<String, String> ids) {
        this.full = load(resource);
        Matcher v = VERSION.matcher(full.lines().findFirst().orElse(""));
        this.version = v.find() ? v.group(1) : "unknown";
        this.sections = parse(full, ids);
        if (sections.isEmpty()) throw new IllegalStateException(resource + " has no '## <n>. Title' sections");
    }

    String full() {
        return full;
    }

    String version() {
        return version;
    }

    Map<String, Section> sections() {
        return sections;
    }

    private static String load(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            if (text.isBlank()) throw new IllegalStateException(resource + " is empty");
            if (text.length() > McpProtocol.MAX_RESULT_CHARS - 2_000) {
                throw new IllegalStateException(resource + " is too long to return in one tool result (" + text.length() + " chars)");
            }
            return text;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + resource, e);
        }
    }

    static Map<String, Section> parse(String text, Map<String, String> ids) {
        Map<String, Section> out = new LinkedHashMap<>();
        String id = null;
        String title = null;
        StringBuilder body = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            Matcher m = HEADING.matcher(line);
            if (m.matches()) {
                if (id != null) out.put(id, new Section(id, title, body.toString().strip()));
                id = ids.getOrDefault(m.group(1), "part-" + m.group(1));
                title = m.group(2).strip();
                body = new StringBuilder(line).append('\n');
            } else if (id != null) {
                body.append(line).append('\n');
            }
        }
        if (id != null) out.put(id, new Section(id, title, body.toString().strip()));
        return out;
    }
}
