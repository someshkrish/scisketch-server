package com.scisketch.render.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * Static UI-text catalog loaded once from {@code i18n/<locale>.json} at startup -- same
 * classpath-resource pattern as {@link PlanCatalog}, chosen over a DB table since these
 * bundles only change on deploy (see DOCUMENTATION.md's i18n section for why).
 *
 * English is the source of truth: any key present in en.json but missing from ta.json or
 * hi.json is backfilled with the English value at load time (and logged), so a caller of
 * {@link #bundle(String)} always gets a complete map and never has to special-case a
 * missing key.
 */
@Component
public class TranslationCatalog {
    private static final Logger LOGGER = Logger.getLogger(TranslationCatalog.class.getName());

    public static final List<LocaleInfo> LOCALES = List.of(
            new LocaleInfo("en", "English"),
            new LocaleInfo("ta", "தமிழ்"),
            new LocaleInfo("hi", "हिन्दी")
    );

    private final Map<String, Map<String, String>> bundlesByLocale = new LinkedHashMap<>();

    @PostConstruct
    void load() {
        Map<String, String> english = loadLocale("en");
        bundlesByLocale.put("en", english);

        for (LocaleInfo locale : LOCALES) {
            if ("en".equals(locale.code())) continue;
            Map<String, String> loaded = loadLocale(locale.code());
            Map<String, String> merged = new LinkedHashMap<>(english);
            merged.putAll(loaded);

            TreeSet<String> missing = new TreeSet<>(english.keySet());
            missing.removeAll(loaded.keySet());
            if (!missing.isEmpty()) {
                LOGGER.warning("Locale '" + locale.code() + "' is missing " + missing.size()
                        + " key(s), falling back to English for: " + missing);
            }
            bundlesByLocale.put(locale.code(), merged);
        }
    }

    private Map<String, String> loadLocale(String code) {
        try (InputStream is = new ClassPathResource("i18n/" + code + ".json").getInputStream()) {
            return new ObjectMapper().readValue(is,
                    new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, String>>() {
                    });
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load i18n/" + code + ".json", e);
        }
    }

    /** Returns the bundle for {@code locale}, falling back to English for an unknown code. */
    public Map<String, String> bundle(String locale) {
        return bundlesByLocale.getOrDefault(locale, bundlesByLocale.get("en"));
    }

    public record LocaleInfo(String code, String nativeName) {
    }
}
