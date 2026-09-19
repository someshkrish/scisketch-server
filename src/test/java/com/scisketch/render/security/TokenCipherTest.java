package com.scisketch.render.security;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TokenCipherTest {
    private static final String KEY_32 =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private TokenCipher cipher(String key, String... profiles) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(profiles);
        return new TokenCipher(key, env);
    }

    @Test
    void roundTrips() {
        TokenCipher c = cipher(KEY_32);
        String token = "ya29.a-long-access-token";
        assertEquals(token, c.decrypt(c.encrypt(token)));
    }

    @Test
    void usesADifferentIvEachCall() {
        TokenCipher c = cipher(KEY_32);
        assertNotEquals(c.encrypt("same"), c.encrypt("same"));
    }

    @Test
    void tamperedCiphertextFails() {
        TokenCipher c = cipher(KEY_32);
        String encrypted = c.encrypt("secret");
        byte[] blob = Base64.getDecoder().decode(encrypted);
        blob[blob.length - 1] ^= 0x01;
        assertThrows(IllegalArgumentException.class,
                () -> c.decrypt(Base64.getEncoder().encodeToString(blob)));
    }

    @Test
    void wrongKeyFails() {
        TokenCipher c1 = cipher(KEY_32);
        TokenCipher c2 = cipher(Base64.getEncoder().encodeToString("another-key-0123456789abcde".getBytes()));
        assertThrows(IllegalArgumentException.class, () -> c2.decrypt(c1.encrypt("secret")));
    }

    @Test
    void emptyKeyMeansUnconfiguredNotBroken() {
        TokenCipher c = cipher("");
        assertFalse(c.isConfigured());
        assertThrows(IllegalStateException.class, () -> c.encrypt("x"));
    }

    @Test
    void invalidKeyFailsFastInProdOnly() {
        assertThrows(IllegalStateException.class, () -> cipher("too-short", "prod"));
        // Dev just warns — must not throw.
        new TokenCipher("too-short", new MockEnvironment());
    }

    @Test
    void ciphertextNeverContainsPlaintext() {
        TokenCipher c = cipher(KEY_32);
        String encrypted = c.encrypt("my-secret-token-value");
        assertFalse(encrypted.contains("my-secret-token-value"));
    }
}
