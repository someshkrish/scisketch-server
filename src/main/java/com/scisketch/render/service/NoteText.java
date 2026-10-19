package com.scisketch.render.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Cleaning and normalising of note text, links and tags. Everything a note holds came from outside, so it is cleaned on the way in. */
final class NoteText {
    /** Control characters other than tab/newline/carriage return, plus zero-width and bidirectional-override characters. */
    private static final Pattern HIDDEN = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t\\r]]|[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Set<String> TRACKING = Set.of("fbclid", "gclid", "dclid", "msclkid", "mc_cid", "mc_eid", "igshid", "yclid", "_hsenc", "_hsmi");
    static final int EXCERPT_LENGTH = 300;
    static final int MAX_TAGS = 20;
    static final int MAX_TAG_LENGTH = 40;

    private NoteText() {
    }

    /** Removes hidden and control characters and normalises line endings; null stays null. Does not trim inner text. */
    static String clean(String s) {
        if (s == null) return null;
        return HIDDEN.matcher(s.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("").strip();
    }

    /** Cleaned and cut to {@code max} characters (for titles and short labels where cutting is fine). */
    static String cleanClip(String s, int max) {
        String c = clean(s);
        if (c == null) return null;
        c = WHITESPACE.matcher(c).replaceAll(" ");
        return c.length() > max ? c.substring(0, max).strip() : c;
    }

    /** Whitespace collapsed to single spaces, cut to the excerpt length. */
    static String excerpt(String s) {
        if (s == null) return null;
        String c = WHITESPACE.matcher(s).replaceAll(" ").strip();
        if (c.isEmpty()) return null;
        return c.length() > EXCERPT_LENGTH ? c.substring(0, EXCERPT_LENGTH).strip() + "…" : c;
    }

    /**
     * An http(s) link with tracking parameters and the fragment removed and the host lower-cased, or null for a blank
     * input. Anything that is not an http(s) link (javascript:, data:, file:, ...) is refused.
     */
    static String canonicalUrl(String raw) {
        String s = clean(raw);
        if (s == null || s.isEmpty()) return null;
        if (s.length() > 2000) throw NoteException.invalid("invalid_url", "The link is too long.");
        try {
            URI uri = new URI(s);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
                throw NoteException.invalid("invalid_url", "Only http and https links can be saved.");
            }
            StringBuilder query = new StringBuilder();
            if (uri.getRawQuery() != null) {
                for (String pair : uri.getRawQuery().split("&")) {
                    String key = pair.contains("=") ? pair.substring(0, pair.indexOf('=')) : pair;
                    String lower = key.toLowerCase(Locale.ROOT);
                    if (pair.isEmpty() || lower.startsWith("utm_") || TRACKING.contains(lower)) continue;
                    if (query.length() > 0) query.append('&');
                    query.append(pair);
                }
            }
            // User info (https://user:pass@host) is dropped: a saved link must never carry credentials.
            return new URI(scheme, null, uri.getHost().toLowerCase(Locale.ROOT), uri.getPort(), uri.getPath(), null, null).toString()
                    + (query.length() > 0 ? "?" + query : "");
        } catch (URISyntaxException e) {
            throw NoteException.invalid("invalid_url", "That is not a valid link.");
        }
    }

    /** Host without a leading "www.", or null. */
    static String domainOf(String canonicalUrl) {
        if (canonicalUrl == null) return null;
        try {
            String host = new URI(canonicalUrl).getHost();
            if (host == null) return null;
            return host.startsWith("www.") ? host.substring(4) : host;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** Lower-cased, de-duplicated, length-limited tags. */
    static List<String> cleanTags(List<String> raw) {
        if (raw == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String t : raw) {
            String c = cleanClip(t, MAX_TAG_LENGTH);
            if (c == null) continue;
            c = c.toLowerCase(Locale.ROOT).replace(",", " ").strip();
            if (!c.isEmpty()) out.add(c);
            if (out.size() >= MAX_TAGS) break;
        }
        return new ArrayList<>(out);
    }

    /** SHA-256 of the parts, in order, so the same selection saved twice has the same hash. */
    static String hash(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String p : parts) {
                digest.update((p == null ? "" : p).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0x1f);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** Body with whitespace runs collapsed, for hashing only. */
    static String normalisedForHash(String body) {
        return body == null ? "" : WHITESPACE.matcher(body).replaceAll(" ").strip();
    }

    /** Escapes anything in a note's text that could close the untrusted-content envelope early. */
    static String escapeEnvelope(String s) {
        return s == null ? "" : s.replace("</untrusted_note", "&lt;/untrusted_note").replace("<untrusted_note", "&lt;untrusted_note");
    }
}
