package com.scisketch.render.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;

/**
 * AES-256-GCM encryption for provider OAuth tokens at rest. Storage format is
 * base64(iv || ciphertext+tag) with a fresh random 12-byte IV per call.
 *
 * An empty key means the cloud-export feature is simply unconfigured — endpoints
 * report it and connect fails — it must never block startup. A key that is set
 * but not 32 base64-decoded bytes fails fast under the prod profile, mirroring
 * SecretStrengthValidator's fail-fast-in-prod / warn-in-dev contract.
 */
@Component
public class TokenCipher {
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_BYTES = 32;

    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public TokenCipher(@Value("${cloud.token-encryption-key:}") String keyBase64, Environment environment) {
        this.key = decode(keyBase64);
        if (key == null) {
            return;
        }
        if (key.length != KEY_BYTES && List.of(environment.getActiveProfiles()).contains("prod")) {
            throw new IllegalStateException(
                    "cloud.token-encryption-key is set but does not decode to 32 bytes; "
                            + "generate one with: openssl rand -base64 32");
        }
    }

    public boolean isConfigured() {
        return key != null;
    }

    public String encrypt(String plaintext) {
        if (key == null) {
            throw new IllegalStateException("Cloud token encryption is not configured");
        }
        try {
            byte[] iv = new byte[IV_LENGTH];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ciphertext, 0, out, iv.length, ciphertext.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("Token encryption failed", e);
        }
    }

    public String decrypt(String encoded) {
        if (key == null) {
            throw new IllegalStateException("Cloud token encryption is not configured");
        }
        try {
            byte[] blob = Base64.getDecoder().decode(encoded);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(TAG_BITS, blob, 0, IV_LENGTH));
            byte[] plaintext = cipher.doFinal(blob, IV_LENGTH, blob.length - IV_LENGTH);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalArgumentException("Token decryption failed (wrong key or tampered data)", e);
        }
    }

    private static byte[] decode(String keyBase64) {
        if (keyBase64 == null || keyBase64.isBlank()) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(keyBase64.trim());
        } catch (IllegalArgumentException e) {
            return new byte[0];
        }
    }
}
