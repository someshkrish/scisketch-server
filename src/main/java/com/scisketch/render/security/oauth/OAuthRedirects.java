package com.scisketch.render.security.oauth;

import java.net.URI;
import java.util.List;
import java.util.Set;

/** Redirect URI rules: what may be registered, and when a requested URI counts as a registered one. */
public final class OAuthRedirects {
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    public static final int MAX_URIS = 5;
    static final int MAX_URI_LENGTH = 500;

    private OAuthRedirects() {
    }

    /**
     * Checks a URI an app wants to register. Only {@code https} (any host) or {@code http} on a
     * loopback address (for apps like Claude Code that listen on localhost) are accepted; no
     * fragments, no embedded credentials, no custom schemes. Throws {@code invalid_redirect_uri}.
     */
    public static String validateForRegistration(String uri) {
        if (uri == null || uri.isBlank() || uri.length() > MAX_URI_LENGTH) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Redirect URI missing or too long.");
        }
        URI parsed;
        try {
            parsed = new URI(uri.trim());
        } catch (Exception e) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Redirect URI is not a valid URL.");
        }
        String scheme = parsed.getScheme();
        String host = parsed.getHost();
        if (scheme == null || host == null || !parsed.isAbsolute()) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Redirect URI must be an absolute URL.");
        }
        if (parsed.getRawFragment() != null || parsed.getRawUserInfo() != null) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Redirect URI must not contain a fragment or credentials.");
        }
        boolean https = "https".equalsIgnoreCase(scheme);
        boolean loopbackHttp = "http".equalsIgnoreCase(scheme) && isLoopback(parsed);
        if (!https && !loopbackHttp) {
            throw OAuthException.badRequest("invalid_redirect_uri", "Redirect URI must use https (or http on localhost).");
        }
        return uri.trim();
    }

    /** True if {@code requested} is one of {@code registered}. Loopback URIs match on any port (RFC 8252 §7.3). */
    public static boolean matches(List<String> registered, String requested) {
        if (requested == null || requested.isBlank()) {
            return false;
        }
        for (String candidate : registered) {
            if (candidate.equals(requested)) {
                return true;
            }
            if (loopbackMatch(candidate, requested)) {
                return true;
            }
        }
        return false;
    }

    private static boolean loopbackMatch(String registered, String requested) {
        try {
            URI a = new URI(registered);
            URI b = new URI(requested);
            return isLoopback(a) && isLoopback(b)
                    && "http".equalsIgnoreCase(a.getScheme()) && "http".equalsIgnoreCase(b.getScheme())
                    && a.getHost().equalsIgnoreCase(b.getHost())
                    && java.util.Objects.equals(a.getRawPath(), b.getRawPath())
                    && java.util.Objects.equals(a.getRawQuery(), b.getRawQuery());
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * What identifies an app by where it sends the user back to: the redirect URIs, with the port of a
     * loopback one left out (a CLI listens on a different free port each run). Two registrations with
     * the same signature are the same app.
     */
    public static Set<String> signature(List<String> uris) {
        Set<String> out = new java.util.TreeSet<>();
        for (String u : uris) {
            try {
                URI parsed = new URI(u);
                out.add(isLoopback(parsed)
                        ? "loopback:" + parsed.getHost().toLowerCase() + java.util.Objects.toString(parsed.getRawPath(), "")
                                + (parsed.getRawQuery() == null ? "" : "?" + parsed.getRawQuery())
                        : u);
            } catch (Exception e) {
                out.add(u);
            }
        }
        return out;
    }

    private static boolean isLoopback(URI uri) {
        return uri.getHost() != null && LOOPBACK_HOSTS.contains(uri.getHost().toLowerCase());
    }

    /** The host shown on the consent screen so the user can see where they are being sent back to. */
    public static String displayHost(String redirectUri) {
        try {
            URI uri = new URI(redirectUri);
            return uri.getHost() == null ? redirectUri : uri.getHost();
        } catch (Exception e) {
            return redirectUri;
        }
    }
}
