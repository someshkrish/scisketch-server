package com.scisketch.render.service;

import java.util.Locale;
import java.util.Set;

/**
 * Server-side password strength policy shared by AuthService's
 * registerManualAccount (signup) and setOrChangePassword (Account
 * Settings). This is the actual gate -- scisketch-client's
 * features/auth/passwordPolicy.js mirrors these same rules for instant
 * feedback, but that copy is UX only and must never be trusted on its own.
 *
 * Follows NIST SP 800-63B / OWASP ASVS V2.1: a length floor plus a
 * commonly-used-password blocklist and a character-variety check, rather
 * than forced periodic rotation or composition theatre.
 */
final class PasswordPolicy {
    static final int MIN_LENGTH = 10;
    static final int MAX_LENGTH = 128;

    // Keep in lockstep with passwordPolicy.js's COMMON_PASSWORDS set.
    private static final Set<String> COMMON_PASSWORDS = Set.of(
            "password", "password1", "password123", "12345678", "123456789", "1234567890",
            "qwerty123", "qwertyuiop", "letmein123", "welcome123", "admin1234", "iloveyou1",
            "sunshine1", "princess1", "football1", "baseball1", "dragon123", "monkey123",
            "master123", "abc123456", "trustno1", "superman1", "1qaz2wsx3edc", "passw0rd",
            "p@ssw0rd", "changeme1", "letmein1234", "qwerty12345", "000000000", "111111111",
            "asdfghjkl", "zxcvbnm123", "1q2w3e4r5t", "michael123", "shadow1234");

    private PasswordPolicy() {
    }

    /**
     * @throws IllegalArgumentException with a user-facing message when {@code rawPassword}
     *         fails the policy. {@code email}/{@code displayName} are optional context for
     *         the "must not contain your email/name" checks.
     */
    static void validate(String rawPassword, String email, String displayName) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("Password is required.");
        }
        if (rawPassword.length() < MIN_LENGTH) {
            throw new IllegalArgumentException("Password must be at least " + MIN_LENGTH + " characters.");
        }
        if (rawPassword.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Password must be " + MAX_LENGTH + " characters or fewer.");
        }

        String lower = rawPassword.toLowerCase(Locale.ROOT);
        if (COMMON_PASSWORDS.contains(lower)) {
            throw new IllegalArgumentException("That password is too common. Please choose a less predictable one.");
        }

        String localPart = localPartOf(email);
        if (localPart != null && localPart.length() >= 3 && lower.contains(localPart.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Password must not contain your email address.");
        }

        String trimmedName = displayName == null ? "" : displayName.trim();
        if (trimmedName.length() >= 3 && lower.contains(trimmedName.toLowerCase(Locale.ROOT))) {
            throw new IllegalArgumentException("Password must not contain your name.");
        }

        if (characterVarietyCount(rawPassword) < 3) {
            throw new IllegalArgumentException(
                    "Password must include at least 3 of: uppercase letters, lowercase letters, numbers, symbols.");
        }
    }

    private static String localPartOf(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : email;
    }

    private static int characterVarietyCount(String password) {
        boolean hasLower = false;
        boolean hasUpper = false;
        boolean hasDigit = false;
        boolean hasSymbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (Character.isLowerCase(c)) {
                hasLower = true;
            } else if (Character.isUpperCase(c)) {
                hasUpper = true;
            } else if (Character.isDigit(c)) {
                hasDigit = true;
            } else {
                hasSymbol = true;
            }
        }
        int count = 0;
        if (hasLower) count++;
        if (hasUpper) count++;
        if (hasDigit) count++;
        if (hasSymbol) count++;
        return count;
    }
}
