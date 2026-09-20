package com.scisketch.render.service;

import com.scisketch.render.modal.CloudProvider;
import com.scisketch.render.modal.CloudStorageConnection;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.CloudExportTargetRepository;
import com.scisketch.render.repository.CloudStorageConnectionRepository;
import com.scisketch.render.security.TokenCipher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class CloudConnectionServiceTest {
    private static final String KEY_32 =
            Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes());

    private CloudStorageConnectionRepository connectionRepository;
    private CloudExportTargetRepository targetRepository;
    private TokenCipher tokenCipher;
    private MockRestServiceServer mockServer;
    private CloudConnectionService service;
    private Users user;

    @BeforeEach
    void setUp() {
        connectionRepository = mock(CloudStorageConnectionRepository.class);
        targetRepository = mock(CloudExportTargetRepository.class);
        tokenCipher = new TokenCipher(KEY_32, new org.springframework.mock.env.MockEnvironment());
        RestTemplate restTemplate = new RestTemplate();
        mockServer = MockRestServiceServer.bindTo(restTemplate).build();
        service = new CloudConnectionService(
                connectionRepository, targetRepository, tokenCipher, KEY_32, restTemplate);

        user = new Users();
        user.setId("u1");

        // @Value fields aren't populated in plain unit tests; listConnections/isProviderConfigured
        // read googleClientId directly.
        try {
            java.lang.reflect.Field clientId = CloudConnectionService.class.getDeclaredField("googleClientId");
            clientId.setAccessible(true);
            clientId.set(service, "client-id");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private void configureServiceProperties() throws Exception {
        java.lang.reflect.Field baseUrl = CloudConnectionService.class.getDeclaredField("baseUrl");
        baseUrl.setAccessible(true);
        baseUrl.set(service, "http://localhost:8080");
        java.lang.reflect.Field clientId = CloudConnectionService.class.getDeclaredField("googleClientId");
        clientId.setAccessible(true);
        clientId.set(service, "client-id");
    }

    // ── returnTo validation ─────────────────────────────────────────────

    @Test
    void returnToAcceptsRelativePaths() {
        assertEquals("/dashboard/account", CloudConnectionService.validateReturnTo("/dashboard/account"));
        assertEquals("/dashboard/account", CloudConnectionService.validateReturnTo(null));
        assertEquals("/dashboard/account", CloudConnectionService.validateReturnTo(""));
    }

    @Test
    void returnToRejectsOpenRedirects() {
        for (String bad : List.of("//evil.com", "https://evil.com", "javascript:alert(1)", "/path:8080")) {
            assertThrows(ResponseStatusException.class, () -> CloudConnectionService.validateReturnTo(bad),
                    "should reject: " + bad);
        }
    }

    @Test
    void returnToRejectsControlCharactersAndSpaces() {
        for (String bad : List.of("/dash board", "/a\rb", "/a\nb", "/a\tb", "/a\u0000b", " /x", "/x ")) {
            assertThrows(ResponseStatusException.class, () -> CloudConnectionService.validateReturnTo(bad),
                    "should reject: " + bad);
        }
        assertEquals("/dashboard/account", CloudConnectionService.validateReturnTo("/dashboard/account"));
    }

    // ── State sign/verify ───────────────────────────────────────────────

    @Test
    void stateRoundTripBindsUserAndReturnTo() throws Exception {
        configureServiceProperties();
        String state = service.signState(Map.of(
                "userId", "u1", "returnTo", "/dashboard/account",
                "exp", System.currentTimeMillis() / 1000 + 600, "nonce", "n"));
        Map<String, Object> claims = service.verifyState(state);
        assertEquals("u1", claims.get("userId"));
        assertEquals("/dashboard/account", claims.get("returnTo"));
    }

    @Test
    void tamperedStateIsRejected() throws Exception {
        configureServiceProperties();
        String state = service.signState(Map.of(
                "userId", "u1", "returnTo", "/dashboard/account",
                "exp", System.currentTimeMillis() / 1000 + 600, "nonce", "n"));
        String forged = state.substring(0, state.length() - 2) + "xx";
        assertThrows(ResponseStatusException.class, () -> service.verifyState(forged));
    }

    @Test
    void expiredStateIsRejected() {
        String state = service.signState(Map.of(
                "userId", "u1", "returnTo", "/dashboard/account",
                "exp", System.currentTimeMillis() / 1000 - 10, "nonce", "n"));
        assertThrows(ResponseStatusException.class, () -> service.verifyState(state));
    }

    @Test
    void stateFromAnotherKeyIsRejected() {
        String otherKey = Base64.getEncoder().encodeToString("another-key-0123456789abcdef".getBytes());
        CloudConnectionService other = new CloudConnectionService(
                connectionRepository, targetRepository, tokenCipher, otherKey, new RestTemplate());
        String foreign = other.signState(Map.of(
                "userId", "u1", "returnTo", "/dashboard/account",
                "exp", System.currentTimeMillis() / 1000 + 600, "nonce", "n"));
        assertThrows(ResponseStatusException.class, () -> service.verifyState(foreign));
    }

    // ── Token exchange (MockRestServiceServer) ──────────────────────────

    @Test
    void connectUrlPointsAtGoogleConsentWithDriveFileScope() throws Exception {
        configureServiceProperties();
        String url = service.buildConnectUrl(user, "/dashboard/account");
        assertTrue(url.startsWith("https://accounts.google.com/o/oauth2/v2/auth"));
        assertTrue(url.contains("scope=" + java.net.URLEncoder.encode(
                CloudConnectionService.DRIVE_FILE_SCOPE + " openid email", StandardCharsets.UTF_8)));
        assertTrue(url.contains("access_type=offline"));
        assertTrue(url.contains("prompt=consent"));
        assertTrue(url.contains("include_granted_scopes=true"));
        assertTrue(url.contains(java.net.URLEncoder.encode(
                "http://localhost:8080/cloud/v1/google/callback", StandardCharsets.UTF_8)));
        assertTrue(url.contains("state="));
    }

    @Test
    void connectFailsWhenUnconfigured() throws Exception {
        java.lang.reflect.Field clientId = CloudConnectionService.class.getDeclaredField("googleClientId");
        clientId.setAccessible(true);
        clientId.set(service, "");
        assertThrows(ResponseStatusException.class, () -> service.buildConnectUrl(user, "/dashboard/account"));
    }

    @Test
    void tokenExchangeEncryptsAndStoresTokens() throws Exception {
        configureServiceProperties();
        when(connectionRepository.findByUserAndProvider(any(), any()))
                .thenReturn(java.util.Optional.empty());

        String idToken = "h." + Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"email\":\"me@gmail.com\"}".getBytes()) + ".s";
        mockServer.expect(requestTo(CloudConnectionService.GOOGLE_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"access_token\":\"PLAIN_ACCESS_TOKEN\",\"refresh_token\":\"PLAIN_REFRESH_TOKEN\","
                                + "\"expires_in\":3600,\"scope\":\"" + CloudConnectionService.DRIVE_FILE_SCOPE
                                + "\",\"id_token\":\"" + idToken + "\"}",
                        MediaType.APPLICATION_JSON));

        service.completeGoogleConnection(user, "auth-code");
        mockServer.verify();

        org.mockito.ArgumentCaptor<CloudStorageConnection> captor =
                org.mockito.ArgumentCaptor.forClass(CloudStorageConnection.class);
        verify(connectionRepository).save(captor.capture());
        CloudStorageConnection saved = captor.getValue();
        assertEquals("me@gmail.com", saved.getAccountEmail());
        // Ciphertext must never equal the plaintext token.
        assertNotEquals("PLAIN_ACCESS_TOKEN", saved.getAccessTokenEnc());
        assertNotEquals("PLAIN_REFRESH_TOKEN", saved.getRefreshTokenEnc());
        assertEquals("PLAIN_ACCESS_TOKEN", tokenCipher.decrypt(saved.getAccessTokenEnc()));
    }

    @Test
    void exchangeWithoutIdTokenKeepsExistingAccountEmail() throws Exception {
        configureServiceProperties();
        CloudStorageConnection existing = new CloudStorageConnection();
        existing.setUser(user);
        existing.setProvider(CloudProvider.GOOGLE_DRIVE);
        existing.setAccessTokenEnc(tokenCipher.encrypt("old-access"));
        existing.setRefreshTokenEnc(tokenCipher.encrypt("old-refresh"));
        existing.setAccountEmail("stored@gmail.com");
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(existing));

        mockServer.expect(requestTo(CloudConnectionService.GOOGLE_TOKEN_URL))
                .andRespond(withSuccess(
                        "{\"access_token\":\"PLAIN_ACCESS_TOKEN\",\"refresh_token\":\"PLAIN_REFRESH_TOKEN\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));

        service.completeGoogleConnection(user, "auth-code");
        mockServer.verify();

        org.mockito.ArgumentCaptor<CloudStorageConnection> captor =
                org.mockito.ArgumentCaptor.forClass(CloudStorageConnection.class);
        verify(connectionRepository).save(captor.capture());
        assertEquals("stored@gmail.com", captor.getValue().getAccountEmail());
        assertEquals("PLAIN_ACCESS_TOKEN", tokenCipher.decrypt(captor.getValue().getAccessTokenEnc()));
    }

    @Test
    void tokenRefreshOnExpiryReturnsFreshAccessToken() throws Exception {
        configureServiceProperties();
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.GOOGLE_DRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("old-access"));
        conn.setRefreshTokenEnc(tokenCipher.encrypt("refresh-token"));
        conn.setExpiresAt(java.time.LocalDateTime.now().minusMinutes(5));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(conn));

        mockServer.expect(requestTo(CloudConnectionService.GOOGLE_TOKEN_URL))
                .andRespond(withSuccess(
                        "{\"access_token\":\"fresh-access\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));

        assertEquals("fresh-access", service.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE));
        mockServer.verify();
    }

    @Test
    void validTokenIsReturnedWithoutNetworkCall() {
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.GOOGLE_DRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("still-valid"));
        conn.setExpiresAt(java.time.LocalDateTime.now().plusHours(1));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(conn));

        assertEquals("still-valid", service.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE));
        mockServer.verify();
    }

    @Test
    void invalidGrantOnRefreshSurfacesCloudAuthExpired() {
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.GOOGLE_DRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("old"));
        conn.setRefreshTokenEnc(tokenCipher.encrypt("dead-refresh"));
        conn.setExpiresAt(java.time.LocalDateTime.now().minusMinutes(5));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(conn));

        mockServer.expect(requestTo(CloudConnectionService.GOOGLE_TOKEN_URL))
                .andRespond(withException(new java.io.IOException(
                        "{\"error\":\"invalid_grant\",\"error_description\":\"Token has been expired or revoked.\"}")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE));
        assertTrue(String.valueOf(ex.getReason()).contains("CLOUD_AUTH_EXPIRED"));
        verify(connectionRepository).delete(conn);
    }

    @Test
    void expiredTokenWithNoRefreshTokenDropsTheConnection() {
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.GOOGLE_DRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("old"));
        conn.setExpiresAt(java.time.LocalDateTime.now().minusMinutes(5));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(conn));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.getValidAccessToken(user, CloudProvider.GOOGLE_DRIVE));
        assertTrue(String.valueOf(ex.getReason()).contains("CLOUD_AUTH_EXPIRED"));
        verify(connectionRepository).delete(conn);
    }

    @Test
    void disconnectRemovesConnectionAndTargets() {
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.GOOGLE_DRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("access"));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(conn));

        mockServer.expect(requestTo(CloudConnectionService.GOOGLE_REVOKE_URL))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        service.disconnect(user, CloudProvider.GOOGLE_DRIVE);
        verify(connectionRepository).delete(conn);
    }

    @Test
    void connectionsListingNeverContainsTokens() {
        when(connectionRepository.findByUserAndProvider(any(), any()))
                .thenReturn(java.util.Optional.empty());

        // Not-connected repo stub; the listing covers every provider and must
        // never include any token field.
        List<Map<String, Object>> rows = service.listConnections(user);
        assertEquals(2, rows.size());
        for (Map<String, Object> row : rows) {
            assertFalse(row.containsKey("accessToken"));
            assertFalse(row.containsKey("refreshToken"));
            assertFalse(row.containsKey("accessTokenEnc"));
            assertFalse(row.containsKey("refreshTokenEnc"));
        }
    }

    private void configureMicrosoft() throws Exception {
        for (String[] f : new String[][]{{"microsoftClientId", "ms-client"}, {"microsoftClientSecret", "ms-secret"},
                {"baseUrl", "http://localhost:3000/api"}}) {
            java.lang.reflect.Field field = CloudConnectionService.class.getDeclaredField(f[0]);
            field.setAccessible(true);
            field.set(service, f[1]);
        }
    }

    @Test
    void onedriveConnectUrlUsesMicrosoftWithFilesReadWriteAndItsOwnCallback() throws Exception {
        configureMicrosoft();
        String url = service.buildConnectUrl(user, "/dashboard/account", CloudProvider.ONEDRIVE);
        assertTrue(url.startsWith(CloudConnectionService.MS_AUTH_URL + "?"));
        assertTrue(url.contains("client_id=ms-client"));
        assertTrue(url.contains("Files.ReadWrite"));
        assertTrue(url.contains("offline_access"));
        assertTrue(url.contains(java.net.URLEncoder.encode("http://localhost:3000/api/cloud/v1/onedrive/callback",
                java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void theStateBindsTheProviderSoAGoogleStateCannotCompleteOneDrive() throws Exception {
        configureMicrosoft();
        String url = service.buildConnectUrl(user, "/dashboard/account", CloudProvider.ONEDRIVE);
        String state = java.net.URLDecoder.decode(url.substring(url.indexOf("state=") + 6), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("ONEDRIVE", service.verifyState(state).get("provider"));
    }

    @Test
    void onedriveExchangeStoresEncryptedTokensAndTakesTheEmailFromPreferredUsername() throws Exception {
        configureMicrosoft();
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.empty());
        String idToken = "h." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"preferred_username\":\"me@outlook.com\"}".getBytes()) + ".s";
        mockServer.expect(requestTo(CloudConnectionService.MS_TOKEN_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(org.springframework.test.web.client.match.MockRestRequestMatchers.content().string(
                        org.hamcrest.Matchers.containsString("client_id=ms-client")))
                .andRespond(withSuccess("{\"access_token\":\"ms-access\",\"refresh_token\":\"ms-refresh\","
                        + "\"expires_in\":3600,\"scope\":\"Files.ReadWrite\",\"id_token\":\"" + idToken + "\"}",
                        MediaType.APPLICATION_JSON));

        service.completeConnection(user, CloudProvider.ONEDRIVE, "code");

        org.mockito.ArgumentCaptor<CloudStorageConnection> saved = org.mockito.ArgumentCaptor.forClass(CloudStorageConnection.class);
        verify(connectionRepository).save(saved.capture());
        CloudStorageConnection conn = saved.getValue();
        assertEquals(CloudProvider.ONEDRIVE, conn.getProvider());
        assertEquals("me@outlook.com", conn.getAccountEmail());
        assertNotEquals("ms-access", conn.getAccessTokenEnc());
        assertEquals("ms-refresh", tokenCipher.decrypt(conn.getRefreshTokenEnc()));
    }

    @Test
    void onedriveRefreshHitsTheMicrosoftEndpointAndKeepsTheRotatedRefreshToken() throws Exception {
        configureMicrosoft();
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.ONEDRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("old"));
        conn.setRefreshTokenEnc(tokenCipher.encrypt("refresh-1"));
        conn.setExpiresAt(java.time.LocalDateTime.now().minusMinutes(5));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.of(conn));
        mockServer.expect(requestTo(CloudConnectionService.MS_TOKEN_URL))
                .andRespond(withSuccess("{\"access_token\":\"fresh\",\"refresh_token\":\"refresh-2\",\"expires_in\":3600}",
                        MediaType.APPLICATION_JSON));

        assertEquals("fresh", service.getValidAccessToken(user, CloudProvider.ONEDRIVE));
        assertEquals("refresh-2", tokenCipher.decrypt(conn.getRefreshTokenEnc()));
    }

    @Test
    void disconnectingOneDriveDoesNotCallGoogleRevoke() {
        CloudStorageConnection conn = new CloudStorageConnection();
        conn.setUser(user);
        conn.setProvider(CloudProvider.ONEDRIVE);
        conn.setAccessTokenEnc(tokenCipher.encrypt("access"));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.of(conn));

        service.disconnect(user, CloudProvider.ONEDRIVE);

        verify(connectionRepository).delete(conn);
        mockServer.verify();
    }

    private CloudStorageConnection connection(String id, CloudProvider provider, boolean preferred) {
        CloudStorageConnection c = new CloudStorageConnection();
        c.setId(id);
        c.setUser(user);
        c.setProvider(provider);
        c.setPreferredForSlides(preferred);
        return c;
    }

    @Test
    void choosingASlidesProviderFlagsThatConnectionAndClearsTheOther() {
        CloudStorageConnection google = connection("g", CloudProvider.GOOGLE_DRIVE, true);
        CloudStorageConnection onedrive = connection("o", CloudProvider.ONEDRIVE, false);
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.of(onedrive));
        when(connectionRepository.findByUser(user)).thenReturn(List.of(google, onedrive));

        service.setSlidesProvider(user, CloudProvider.ONEDRIVE);

        assertTrue(onedrive.isPreferredForSlides());
        assertFalse(google.isPreferredForSlides());
    }

    @Test
    void choosingAProviderThatIsNotConnectedIs409() {
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.empty());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.setSlidesProvider(user, CloudProvider.ONEDRIVE));
        assertEquals("CLOUD_NOT_CONNECTED", ex.getReason());
    }

    @Test
    void theConnectionsListingReportsThePreferredProvider() {
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.GOOGLE_DRIVE))
                .thenReturn(java.util.Optional.of(connection("g", CloudProvider.GOOGLE_DRIVE, true)));
        when(connectionRepository.findByUserAndProvider(user, CloudProvider.ONEDRIVE)).thenReturn(java.util.Optional.empty());

        List<Map<String, Object>> rows = service.listConnections(user);

        assertEquals(true, rows.get(0).get("preferredForSlides"));
        assertEquals(false, rows.get(1).get("preferredForSlides"));
    }
}
