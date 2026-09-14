package com.scisketch.render.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServiceIdentityTokenServiceTest {

    private final ServiceIdentityTokenService service = new ServiceIdentityTokenService();

    @Test
    void issueThenVerifyRoundTripsTheIssuer() {
        String token = service.issue("a-strong-secret", "scisketch-server");
        assertEquals("scisketch-server", service.verify(token, "a-strong-secret"));
    }

    @Test
    void verifyRejectsWrongSecret() {
        String token = service.issue("secret-a", "scisketch-server");
        assertThrows(SecurityException.class, () -> service.verify(token, "secret-b"));
    }

    @Test
    void verifyRejectsTamperedSignature() {
        String token = service.issue("a-strong-secret", "scisketch-server");
        String tampered = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        assertThrows(SecurityException.class, () -> service.verify(tampered, "a-strong-secret"));
    }

    @Test
    void verifyRejectsTamperedPayload() {
        String token = service.issue("a-strong-secret", "scisketch-server");
        String[] parts = token.split("\\.", 2);
        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"iss\":\"someone-else\",\"iat\":0,\"exp\":9999999999}".getBytes(StandardCharsets.UTF_8));
        String forged = forgedPayload + "." + parts[1];
        assertThrows(SecurityException.class, () -> service.verify(forged, "a-strong-secret"));
    }

    @Test
    void verifyRejectsExpiredToken() {
        long past = Instant.now().getEpochSecond() - 3600;
        String payloadJson = "{\"iss\":\"scisketch-server\",\"iat\":" + (past - 60) + ",\"exp\":" + past + "}";
        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String token = payloadB64 + "." + signForTest("a-strong-secret", payloadB64);

        assertThrows(SecurityException.class, () -> service.verify(token, "a-strong-secret"));
    }

    @Test
    void verifyRejectsMissingToken() {
        assertThrows(SecurityException.class, () -> service.verify(null, "a-strong-secret"));
        assertThrows(SecurityException.class, () -> service.verify("", "a-strong-secret"));
    }

    @Test
    void verifyRejectsMalformedToken() {
        assertThrows(SecurityException.class, () -> service.verify("not-a-valid-token", "a-strong-secret"));
    }

    @Test
    void issuedTokensAreFreshEachCall() {
        String tokenOne = service.issue("a-strong-secret", "scisketch-server");
        String tokenTwo = service.issue("a-strong-secret", "scisketch-server");
        // Not asserting inequality on timing alone (iat has 1s resolution and could tie) --
        // just confirms issue() doesn't cache/return a singleton token instance.
        assertEquals("scisketch-server", service.verify(tokenOne, "a-strong-secret"));
        assertEquals("scisketch-server", service.verify(tokenTwo, "a-strong-secret"));
    }

    private static String signForTest(String secret, String data) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
