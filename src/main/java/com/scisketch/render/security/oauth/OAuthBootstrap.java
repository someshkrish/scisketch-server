package com.scisketch.render.security.oauth;

import com.scisketch.render.service.OAuthService;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.logging.Logger;

/** Registers the browser extension as an OAuth client from configuration on every start. */
@Component
public class OAuthBootstrap {
    private static final Logger LOGGER = Logger.getLogger(OAuthBootstrap.class.getName());

    private final OAuthService oauthService;

    public OAuthBootstrap(OAuthService oauthService) {
        this.oauthService = oauthService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void registerBuiltInClients() {
        try {
            oauthService.syncExtensionClient();
        } catch (Exception e) {
            // A bad config value must not stop the app from starting; the extension simply cannot sign in.
            LOGGER.warning("Could not register the extension OAuth client: " + e.getMessage());
        }
    }
}
