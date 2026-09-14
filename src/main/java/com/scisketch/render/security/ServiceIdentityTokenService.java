package com.scisketch.render.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The one place in this service that does HMAC work for internal service-to-service auth.
 *
 * <p>Token shape: {@code base64url(json({"iss","iat","exp"})) + "." + base64url(HMAC-SHA256(secret,
 * payload))}. Not a JWT library -- the claim set is three fields and {@link Mac}/{@link
 * MessageDigest} are already JDK builtins, so pulling one in isn't warranted.</p>
 *
 * <p>Deliberately does NOT take an "expected issuer" here: this service only proves who signed a
 * token and that it hasn't expired. Deciding whether that issuer is who a given route expects is
 * the caller's job (see {@link RequireServiceCaller} / {@link RequireServiceCallerInterceptor}),
 * keeping this class reusable for every internal route rather than baking in one route's
 * expectations.</p>
 */
@Component
public class ServiceIdentityTokenService {

    /** Freshly minted per outbound call, so a captured token stops working within a minute. */
    private static final long TTL_SECONDS = 60;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public String issue(String secret, String issuer) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", issuer);
        payload.put("iat", now);
        payload.put("exp", now + TTL_SECONDS);

        String payloadB64 = encode(writeJson(payload));
        return payloadB64 + "." + sign(secret, payloadB64);
    }

    /** Returns the verified issuer on success; throws {@link SecurityException} on any failure. */
    public String verify(String token, String secret) {
        if (token == null || token.isBlank()) {
            throw new SecurityException("Missing service token");
        }
        int dot = token.indexOf('.');
        if (dot < 0) {
            throw new SecurityException("Malformed service token");
        }
        String payloadB64 = token.substring(0, dot);
        String signature = token.substring(dot + 1);

        String expectedSignature = sign(secret, payloadB64);
        if (!MessageDigest.isEqual(
                expectedSignature.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8))) {
            throw new SecurityException("Invalid service token signature");
        }

        Map<?, ?> payload = readJson(decode(payloadB64));
        Object issuer = payload.get("iss");
        Object expiry = payload.get("exp");

        if (!(issuer instanceof String issuerName) || issuerName.isBlank()) {
            throw new SecurityException("Malformed service token payload");
        }
        if (!(expiry instanceof Number expiryNumber) || Instant.now().getEpochSecond() > expiryNumber.longValue()) {
            throw new SecurityException("Service token expired");
        }
        return issuerName;
    }

    private String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return encode(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to compute service token signature", e);
        }
    }

    private String writeJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to serialize service token payload", e);
        }
    }

    private Map<?, ?> readJson(byte[] json) {
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (Exception e) {
            throw new SecurityException("Malformed service token payload");
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String encode(String value) {
        return encode(value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] decode(String value) {
        return Base64.getUrlDecoder().decode(value);
    }
}
