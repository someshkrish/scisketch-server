package com.scisketch.render.security.oauth;

/**
 * An OAuth protocol error with the RFC 6749 {@code error} code the caller must see. At the
 * authorization step, {@link #redirectable()} says whether it is safe to send the user back to the
 * app with the error (only once the client and redirect URI have both been verified); otherwise the
 * consent page shows the error itself, because redirecting to an unverified URI would be an open redirect.
 */
public class OAuthException extends RuntimeException {
    private final String error;
    private final int status;
    private final boolean redirectable;
    private final String redirectUri;
    private final String state;

    public OAuthException(int status, String error, String description) {
        this(status, error, description, null, null);
    }

    private OAuthException(int status, String error, String description, String redirectUri, String state) {
        super(description);
        this.error = error;
        this.status = status;
        this.redirectUri = redirectUri;
        this.state = state;
        this.redirectable = redirectUri != null;
    }

    public static OAuthException badRequest(String error, String description) {
        return new OAuthException(400, error, description);
    }

    /** The token endpoint's answer to a bad code / refresh token / verifier. */
    public static OAuthException invalidGrant(String description) {
        return new OAuthException(400, "invalid_grant", description);
    }

    /** Unknown client. 401 (not 400) is what lets claude.ai drop its cached registration and register again. */
    public static OAuthException invalidClient(String description) {
        return new OAuthException(401, "invalid_client", description);
    }

    /** Same error, but safe to return to the app's verified redirect URI. */
    public OAuthException redirectTo(String redirectUri, String state) {
        return new OAuthException(status, error, getMessage(), redirectUri, state);
    }

    public String error() { return error; }
    public int status() { return status; }
    public boolean redirectable() { return redirectable; }
    public String redirectUri() { return redirectUri; }
    public String state() { return state; }
}
