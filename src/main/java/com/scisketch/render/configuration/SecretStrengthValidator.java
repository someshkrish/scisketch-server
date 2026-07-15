package com.scisketch.render.configuration;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Fails fast at startup when internal service secrets are missing, too short, or left at their
 * well-known development defaults while running under the {@code prod} profile.
 *
 * <p>Dev/test keep the convenient defaults so local Docker Compose still boots; production is held
 * to a real minimum-strength bar so a forgotten {@code secret_token} can never reach the network.</p>
 */
@Component
public class SecretStrengthValidator {
    private static final Logger LOGGER = Logger.getLogger(SecretStrengthValidator.class.getName());
    private static final int MIN_TOKEN_LENGTH = 24;
    private static final List<String> KNOWN_WEAK_TOKENS = List.of(
            "secret_token", "secret_callback_token", "changeit", "password", "changeme");

    private final Environment environment;

    @Value("${export.callback.token:}")
    private String callbackToken;

    @Value("${export.microservice.token:}")
    private String nodeToken;

    @Value("${scisketch.utils.token:}")
    private String utilsToken;

    public SecretStrengthValidator(Environment environment) {
        this.environment = environment;
    }

    @PostConstruct
    public void validate() {
        boolean isProd = List.of(environment.getActiveProfiles()).contains("prod");

        Map<String, String> tokens = Map.of(
                "export.callback.token", callbackToken,
                "export.microservice.token", nodeToken,
                "scisketch.utils.token", utilsToken);

        for (Map.Entry<String, String> entry : tokens.entrySet()) {
            checkToken(entry.getKey(), entry.getValue(), isProd);
        }
    }

    private void checkToken(String name, String value, boolean isProd) {
        boolean weak = value == null
                || value.isBlank()
                || value.length() < MIN_TOKEN_LENGTH
                || KNOWN_WEAK_TOKENS.contains(value.toLowerCase());

        if (!weak) {
            return;
        }

        String message = String.format(
                "Internal secret '%s' is missing, shorter than %d chars, or a known default. "
                        + "Set a strong value via environment variables before deploying.",
                name, MIN_TOKEN_LENGTH);

        if (isProd) {
            throw new IllegalStateException(message);
        }
        LOGGER.warning("[dev] " + message);
    }
}
