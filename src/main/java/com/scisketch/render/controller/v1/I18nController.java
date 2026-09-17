package com.scisketch.render.controller.v1;

import com.scisketch.render.filter.access.PublicEndpoint;
import com.scisketch.render.service.TranslationCatalog;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Serves the UI-text bundles backing the client's i18n context -- public because the
 * landing page, public template gallery and login screen all need translated copy before
 * a visitor has any session at all (see {@link PublicEndpoint}/GuestAccessResolver).
 */
@RestController
@RequestMapping("/i18n/v1")
public class I18nController {

    private final TranslationCatalog translationCatalog;

    public I18nController(TranslationCatalog translationCatalog) {
        this.translationCatalog = translationCatalog;
    }

    @PublicEndpoint
    @GetMapping("/bundle/{locale}")
    public ResponseEntity<Map<String, String>> bundle(@PathVariable String locale) {
        // Deliberately uncached -- a content edit here (a fixed typo, a newly-translated
        // key) must reach every open tab on its next language switch, not sit behind a
        // browser's HTTP cache for up to an hour showing stale/raw keys. Bundles are
        // small and fetched once per reload, so the request-count cost of no-store is
        // negligible next to the correctness bug caching one caused.
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(translationCatalog.bundle(locale));
    }

    @PublicEndpoint
    @GetMapping("/locales")
    public List<TranslationCatalog.LocaleInfo> locales() {
        return TranslationCatalog.LOCALES;
    }
}
