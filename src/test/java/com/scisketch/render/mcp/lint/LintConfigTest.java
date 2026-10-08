package com.scisketch.render.mcp.lint;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shared rule definition and the i18n bundles agree: every declared key is translated everywhere, every rule has its chip name. */
class LintConfigTest {
    private static Map<String, String> bundle(String locale) throws Exception {
        try (InputStream in = new ClassPathResource("i18n/" + locale + ".json").getInputStream()) {
            return new ObjectMapper().readValue(in, new TypeReference<Map<String, String>>() { });
        }
    }

    @Test
    void everyDeclaredMessageKeyAndRuleNameExistsInAllLocalesWithTheSamePlaceholders() throws Exception {
        Map<String, String> en = bundle("en");
        Set<String> keys = new TreeSet<>(LintConfig.get().allKeys());
        for (String rule : LintConfig.get().ruleIds()) keys.add("lint.rule." + rule);
        assertTrue(keys.size() > 40);
        for (String locale : new String[] {"en", "ta", "hi"}) {
            Map<String, String> b = bundle(locale);
            for (String key : keys) {
                assertTrue(b.containsKey(key), locale + " is missing " + key);
                assertEquals(placeholders(en.get(key)), placeholders(b.get(key)), locale + " " + key + " must use the same {{placeholders}} as English");
            }
        }
    }

    @Test
    void theRulesInTheCodeAreExactlyTheOnesInTheSharedFile() {
        assertEquals(LintConfig.get().ruleIds(), SlideLint.RULES);
        assertEquals(60, SlideLint.MAX_ISSUES);
        assertEquals(16, SlideLint.RULES.size());
    }

    @Test
    void messagesRenderTheirPlaceholdersAndLeaveUnknownOnesVisible() {
        assertEquals("'Hi' is 7px", LintMessages.render("'{{label}}' is {{size}}px", Map.of("label", "Hi", "size", 7L)));
        assertEquals("ratio 3:1", LintMessages.render("ratio {{need}}:1", Map.of("need", 3.0)));
        assertEquals("ratio 4.5:1", LintMessages.render("ratio {{need}}:1", Map.of("need", 4.5)));
        assertEquals("{{missing}}", LintMessages.render("{{missing}}", Map.of()));
    }

    private static Set<String> placeholders(String template) {
        Set<String> out = new TreeSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\\{\\s*(\\w+)\\s*}}").matcher(template);
        while (m.find()) out.add(m.group(1));
        return out;
    }
}
