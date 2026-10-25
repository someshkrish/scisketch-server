package com.scisketch.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.security.oauth.Pkce;
import com.scisketch.render.service.PlatformRenderClient;
import com.scisketch.render.service.S3Service;
import com.scisketch.render.service.ThumbnailRenderService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The OAuth server through the real application: discovery documents, dynamic registration, the
 * consent calls (cookie session), the token endpoint (PKCE, rotation, replay detection), and proof
 * that an issued token reaches /mcp with exactly the approved scopes and nothing else.
 */
@SpringBootTest(properties = {
        "app.db-init-mode=migrate",
        "oauth.issuer=https://api.example.test",
        "oauth.authorization-url=https://app.example.test/oauth/authorize",
        "oauth.extension-redirect-uris=https://extidextidextidextidextidextidex.chromiumapp.org/cb",
        "oauth.extension-scopes=profile:read",
        "oauth.register-per-hour=100000"
})
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("dev")
class OAuthWebTest {
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RESOURCE = "https://api.example.test/mcp";
    private static final String CLAUDE_REDIRECT = "https://claude.ai/api/mcp/auth_callback";
    private static final String EXT_REDIRECT = "https://extidextidextidextidextidextidex.chromiumapp.org/cb";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @MockBean JwtDecoder jwtDecoder;
    @MockBean S3Service s3Service;
    @MockBean PlatformRenderClient platform;
    @MockBean ThumbnailRenderService thumbnailRenderService;
    @MockBean com.scisketch.render.service.PdbRcsbClient rcsb;
    @MockBean com.scisketch.render.service.PdbMetadataService pdbMetadata;

    private String run;

    @BeforeEach
    void setUp() {
        run = UUID.randomUUID().toString().substring(0, 8);
        when(jwtDecoder.decode(anyString())).thenAnswer(inv -> {
            String token = inv.getArgument(0);   // the cookie value IS the user id
            return Jwt.withTokenValue(token).header("alg", "none").claim("userId", token).claim("sessionVersion", 1)
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        });
        for (String u : new String[] {"u1", "u2"}) {
            String id = u + "-" + run;
            jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) VALUES (?,?,?,now(),now())", id, id + "@x.io", "User " + u);
            jdbc.update("INSERT INTO user_session_state (user_id, session_version) VALUES (?, 1)", id);
        }
        jdbc.update("INSERT INTO organizations (id, name, created_at) VALUES (?, 'Lab', now())", id("org"));
        jdbc.update("INSERT INTO org_memberships (id, org_id, user_id, is_home_org, role, status, joined_at) "
                + "VALUES (?,?,?,false,'OWNER','ACTIVE',now())", UUID.randomUUID().toString(), id("org"), id("u1"));
    }

    private String id(String base) { return base + "-" + run; }
    private Cookie asU1() { return new Cookie("jwt_token", id("u1")); }

    // ---- discovery ---------------------------------------------------------------------------------

    @Test
    void discoveryDocumentsArePublicAndAdvertiseOnlyWhatIsSupported() throws Exception {
        JsonNode as = JSON.readTree(mvc.perform(get("/.well-known/oauth-authorization-server"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(as.get("issuer").asText()).isEqualTo("https://api.example.test");
        assertThat(as.get("authorization_endpoint").asText()).isEqualTo("https://app.example.test/oauth/authorize");
        assertThat(as.get("token_endpoint").asText()).isEqualTo("https://api.example.test/oauth/token");
        assertThat(as.get("registration_endpoint").asText()).isEqualTo("https://api.example.test/oauth/register");
        assertThat(as.get("code_challenge_methods_supported")).hasSize(1);
        assertThat(as.get("code_challenge_methods_supported").get(0).asText()).isEqualTo("S256");
        assertThat(as.get("token_endpoint_auth_methods_supported").get(0).asText()).isEqualTo("none");
        assertThat(as.toString()).doesNotContain(":delete");

        JsonNode pr = JSON.readTree(mvc.perform(get("/.well-known/oauth-protected-resource/mcp"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(pr.get("resource").asText()).isEqualTo(RESOURCE);
        assertThat(pr.get("authorization_servers").get(0).asText()).isEqualTo("https://api.example.test");
    }

    @Test
    void mcpAnswers401WithAPointerToTheResourceMetadata() throws Exception {
        MockHttpServletResponse none = mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertThat(none.getHeader("WWW-Authenticate"))
                .isEqualTo("Bearer resource_metadata=\"https://api.example.test/.well-known/oauth-protected-resource\"");

        MockHttpServletResponse bad = mvc.perform(post("/mcp").header("Authorization", "Bearer sk_sci_nope")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertThat(bad.getHeader("WWW-Authenticate")).contains("resource_metadata=");
    }

    // ---- registration ------------------------------------------------------------------------------

    @Test
    void registrationAcceptsHttpsAndLoopbackAndRefusesTheRest() throws Exception {
        JsonNode ok = register("Claude Code", "[\"http://localhost:3118/callback\",\"" + CLAUDE_REDIRECT + "\"]");
        assertThat(ok.get("client_id").asText()).startsWith("scic_");
        assertThat(ok.get("token_endpoint_auth_method").asText()).isEqualTo("none");

        for (String bad : new String[] {
                "[\"http://evil.example/cb\"]", "[\"myapp://cb\"]", "[\"https://a.example/cb#frag\"]",
                "[\"https://user:pw@a.example/cb\"]", "[]", "[\"not a url\"]" }) {
            mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"client_name\":\"x\",\"redirect_uris\":" + bad + "}"))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"client_name\":\"x\",\"redirect_uris\":[\"" + CLAUDE_REDIRECT + "\"],\"token_endpoint_auth_method\":\"client_secret_basic\"}"))
                .andExpect(status().isBadRequest());
    }

    // ---- consent -----------------------------------------------------------------------------------

    @Test
    void consentNeedsASignedInBrowserSessionAndRefusesApiTokens() throws Exception {
        String client = registerClaude();
        String url = infoUrl(client, CLAUDE_REDIRECT, "sketch:read", challenge(verifier()));
        mvc.perform(get(url)).andExpect(status().isUnauthorized());

        // An OAuth access token is an API token: it must never be able to approve another app.
        JsonNode tokens = exchange(client, approve(client, CLAUDE_REDIRECT, "sketch:read", List.of("sketch:read")), CLAUDE_REDIRECT);
        mvc.perform(get(url).header("Authorization", "Bearer " + tokens.get("access_token").asText()))
                .andExpect(status().isForbidden());
    }

    @Test
    void consentInfoOffersNoDeleteScopesAndListsTheUsersWorkspaces() throws Exception {
        String client = registerClaude();
        JsonNode info = JSON.readTree(mvc.perform(get(infoUrl(client, CLAUDE_REDIRECT, "sketch:read sketch:delete graph:write", challenge(verifier())))
                        .cookie(asU1())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        List<String> scopes = new ArrayList<>();
        info.get("scopes").forEach(s -> scopes.add(s.get("scope").asText()));
        assertThat(scopes).containsExactlyInAnyOrder("sketch:read", "graph:write");
        assertThat(info.at("/client/name").asText()).isEqualTo("Claude");
        assertThat(info.at("/client/redirectHost").asText()).isEqualTo("claude.ai");
        assertThat(info.at("/client/verified").asBoolean()).isFalse();
        assertThat(info.get("workspaces").get(0).get("id").asText()).isEqualTo(id("org"));
    }

    @Test
    void anUnregisteredRedirectIsNeverRedirectedTo() throws Exception {
        String client = registerClaude();
        String body = mvc.perform(get(infoUrl(client, "https://evil.example/steal", "sketch:read", challenge(verifier()))).cookie(asU1()))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        JsonNode err = JSON.readTree(body);
        assertThat(err.get("error").asText()).isEqualTo("invalid_request");
        assertThat(err.has("redirectTo")).isFalse();
    }

    @Test
    void aRequestWithoutPkceIsSentBackToTheAppWithAnError() throws Exception {
        String client = registerClaude();
        String url = "/oauth/v1/authorize-info?client_id=" + client + "&redirect_uri=" + enc(CLAUDE_REDIRECT)
                + "&response_type=code&scope=sketch:read&state=abc";
        JsonNode err = JSON.readTree(mvc.perform(get(url).cookie(asU1())).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString());
        assertThat(err.get("error").asText()).isEqualTo("invalid_request");
        assertThat(err.get("redirectTo").asText()).startsWith(CLAUDE_REDIRECT).contains("error=invalid_request").contains("state=abc");
    }

    @Test
    void denyingSendsAccessDeniedBackToTheApp() throws Exception {
        String client = registerClaude();
        verifier = verifier();
        Map<String, Object> body = decision(client, CLAUDE_REDIRECT, "sketch:read", challenge(verifier), "deny", List.of(), id("org"));
        JsonNode res = postJson("/oauth/v1/authorize", body);
        assertThat(res.get("redirectTo").asText()).contains("error=access_denied").contains("state=xyz");
    }

    @Test
    void youCannotApproveForAWorkspaceYouDoNotBelongTo() throws Exception {
        String client = registerClaude();
        verifier = verifier();
        Map<String, Object> body = decision(client, CLAUDE_REDIRECT, "sketch:read", challenge(verifier), "allow", List.of("sketch:read"), "someone-elses-org");
        mvc.perform(post("/oauth/v1/authorize").cookie(asU1()).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void approvingAScopeThatWasNotOfferedIsRefused() throws Exception {
        String client = registerClaude();
        verifier = verifier();
        Map<String, Object> body = decision(client, CLAUDE_REDIRECT, "sketch:read", challenge(verifier), "allow", List.of("sketch:read", "sketch:delete"), id("org"));
        mvc.perform(post("/oauth/v1/authorize").cookie(asU1()).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theConsentPostNeedsTheCsrfHeader() throws Exception {
        String client = registerClaude();
        verifier = verifier();
        Map<String, Object> body = decision(client, CLAUDE_REDIRECT, "sketch:read", challenge(verifier), "allow", List.of("sketch:read"), id("org"));
        mvc.perform(post("/oauth/v1/authorize").cookie(asU1())
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andExpect(status().isForbidden());
    }

    // ---- the whole flow ----------------------------------------------------------------------------

    @Test
    void anApprovedAppGetsATokenThatWorksOnMcpWithOnlyTheApprovedScopes() throws Exception {
        String client = registerClaude();
        String redirect = approve(client, CLAUDE_REDIRECT, "profile:read sketch:read", List.of("profile:read"));
        assertThat(redirect).startsWith(CLAUDE_REDIRECT + "?").contains("iss=").contains("state=xyz");

        JsonNode t = exchange(client, redirect, CLAUDE_REDIRECT);
        assertThat(t.get("token_type").asText()).isEqualTo("Bearer");
        assertThat(t.get("scope").asText()).isEqualTo("profile:read");
        assertThat(t.get("expires_in").asLong()).isBetween(3500L, 3600L);
        assertThat(t.get("refresh_token").asText()).startsWith("scirt_");
        String access = t.get("access_token").asText();
        assertThat(access).startsWith("sk_sci_");

        List<String> tools = toolNames(access);
        assertThat(tools).contains("whoami").doesNotContain("list_sketches");
        JsonNode who = rpc(access, "tools/call", "{\"name\":\"whoami\",\"arguments\":{}}");
        assertThat(who.at("/result/isError").asBoolean()).isFalse();
    }

    @Test
    void theTokenEndpointRefusesABadVerifierAndALaterReplayRevokesWhatTheCodeMade() throws Exception {
        String client = registerClaude();
        String redirect = approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read"));
        String code = codeOf(redirect);

        assertThat(tokenError(client, code, CLAUDE_REDIRECT, "x".repeat(50))).isEqualTo("invalid_grant");
        assertThat(tokenError(client, code, "https://claude.ai/other", verifier)).isEqualTo("invalid_grant");

        JsonNode t = tokenOk(client, code, CLAUDE_REDIRECT, verifier);
        String access = t.get("access_token").asText();
        mvc.perform(post("/mcp").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).andExpect(status().isOk());

        // The same code again means it leaked: refused, and the token it produced is revoked.
        assertThat(tokenError(client, code, CLAUDE_REDIRECT, verifier)).isEqualTo("invalid_grant");
        mvc.perform(post("/mcp").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).andExpect(status().isUnauthorized());
    }

    @Test
    void anUnknownClientGets401InvalidClient() throws Exception {
        mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "authorization_code").param("client_id", "nope").param("code", "c"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED).param("grant_type", "password"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void refreshRotatesAndReusingAnOldRefreshTokenEndsTheGrant() throws Exception {
        String client = registerClaude();
        JsonNode first = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        String a1 = first.get("access_token").asText();
        String r1 = first.get("refresh_token").asText();

        JsonNode second = refresh(client, r1);
        String a2 = second.get("access_token").asText();
        String r2 = second.get("refresh_token").asText();
        assertThat(a2).isNotEqualTo(a1);
        assertThat(r2).isNotEqualTo(r1);
        assertThat(mcpStatus(a1)).isEqualTo(401);
        assertThat(mcpStatus(a2)).isEqualTo(200);

        // Right after a rotation an old token is probably a lost response: refused, grant kept.
        assertThat(refreshError(client, r1)).isEqualTo("invalid_grant");
        assertThat(mcpStatus(a2)).isEqualTo(200);

        // Later it is treated as theft: the whole grant dies.
        jdbc.update("UPDATE api_tokens SET refresh_rotated_at = now() - interval '5 minutes' WHERE client_id = ? AND user_id = ?", client, id("u1"));
        assertThat(refreshError(client, r1)).isEqualTo("invalid_grant");
        assertThat(mcpStatus(a2)).isEqualTo(401);
        assertThat(refreshError(client, r2)).isEqualTo("invalid_grant");
    }

    @Test
    void aRefreshTokenOnlyWorksForTheAppItWasIssuedTo() throws Exception {
        String client = registerClaude();
        String other = register("Other", "[\"https://other.example/cb\"]").get("client_id").asText();
        JsonNode t = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        assertThat(refreshError(other, t.get("refresh_token").asText())).isEqualTo("invalid_grant");
    }

    @Test
    void revokingEndsTheConnection() throws Exception {
        String client = registerClaude();
        JsonNode t = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        mvc.perform(post("/oauth/revoke").contentType(MediaType.APPLICATION_FORM_URLENCODED).param("token", t.get("refresh_token").asText()))
                .andExpect(status().isOk());
        assertThat(mcpStatus(t.get("access_token").asText())).isEqualTo(401);
        // Unknown tokens are accepted silently (RFC 7009).
        mvc.perform(post("/oauth/revoke").contentType(MediaType.APPLICATION_FORM_URLENCODED).param("token", "whatever"))
                .andExpect(status().isOk());
    }

    @Test
    void connectedAppsAreListedInAccountSettingsAndRevocableThere() throws Exception {
        String client = registerClaude();
        JsonNode t = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);

        JsonNode list = JSON.readTree(mvc.perform(get("/accounts/v1/tokens").cookie(asU1()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list.get("tokens")).isEmpty();           // hand-made tokens are not mixed with apps
        assertThat(list.get("apps")).hasSize(1);
        JsonNode app = list.get("apps").get(0);
        assertThat(app.get("name").asText()).isEqualTo("Claude");
        assertThat(app.get("orgName").asText()).isEqualTo("Lab");
        assertThat(app.get("redirectHosts")).hasSize(1);
        assertThat(app.get("redirectHosts").get(0).asText()).isEqualTo("claude.ai");

        mvc.perform(delete("/accounts/v1/tokens/" + app.get("id").asText()).cookie(asU1()).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());
        assertThat(mcpStatus(t.get("access_token").asText())).isEqualTo(401);
        assertThat(refreshError(client, t.get("refresh_token").asText())).isEqualTo("invalid_grant");
    }

    @Test
    void reapprovingReplacesTheEarlierConnectionOfTheSameApp() throws Exception {
        String client = registerClaude();
        JsonNode one = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        JsonNode two = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        assertThat(mcpStatus(one.get("access_token").asText())).isEqualTo(401);
        assertThat(mcpStatus(two.get("access_token").asText())).isEqualTo(200);
    }

    @Test
    void reconnectingAWebAppThatRegisteredAgainReplacesItsEarlierConnection() throws Exception {
        String first = registerClaude();
        JsonNode one = exchange(first, approve(first, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        String second = registerClaude();           // claude.ai registers a fresh client on every reconnect
        JsonNode two = exchange(second, approve(second, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);

        assertThat(mcpStatus(one.get("access_token").asText())).isEqualTo(401);
        assertThat(mcpStatus(two.get("access_token").asText())).isEqualTo(200);
        JsonNode list = JSON.readTree(mvc.perform(get("/accounts/v1/tokens").cookie(asU1()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(list.get("apps")).hasSize(1);
    }

    @Test
    void anAppWithTheSameNameButOtherRedirectsDoesNotReplaceTheEarlierOne() throws Exception {
        String claude = registerClaude();
        JsonNode one = exchange(claude, approve(claude, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);

        String other = register("Claude", "[\"https://elsewhere.example/callback\"]").get("client_id").asText();
        exchange(other, approve(other, "https://elsewhere.example/callback", "profile:read", List.of("profile:read")),
                "https://elsewhere.example/callback");
        assertThat(mcpStatus(one.get("access_token").asText())).isEqualTo(200);
    }

    @Test
    void reconnectingALoopbackAppOnAnotherPortReplacesItsEarlierConnection() throws Exception {
        String cliA = register("Claude Code", "[\"http://localhost:41001/callback\"]").get("client_id").asText();
        JsonNode a = exchange(cliA, approve(cliA, "http://localhost:41001/callback", "profile:read", List.of("profile:read")),
                "http://localhost:41001/callback");
        String cliB = register("Claude Code", "[\"http://localhost:52002/callback\"]").get("client_id").asText();
        JsonNode b = exchange(cliB, approve(cliB, "http://localhost:52002/callback", "profile:read", List.of("profile:read")),
                "http://localhost:52002/callback");
        assertThat(mcpStatus(a.get("access_token").asText())).isEqualTo(401);
        assertThat(mcpStatus(b.get("access_token").asText())).isEqualTo(200);

        String other = register("Claude Code", "[\"http://localhost:52003/other\"]").get("client_id").asText();
        exchange(other, approve(other, "http://localhost:52003/other", "profile:read", List.of("profile:read")),
                "http://localhost:52003/other");
        assertThat(mcpStatus(b.get("access_token").asText())).isEqualTo(200);   // a different path is a different app
    }

    @Test
    void leavingTheWorkspaceKillsTheConnection() throws Exception {
        String client = registerClaude();
        JsonNode t = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT);
        jdbc.update("UPDATE org_memberships SET status = 'REMOVED' WHERE user_id = ?", id("u1"));
        assertThat(mcpStatus(t.get("access_token").asText())).isEqualTo(401);
    }

    // ---- the built-in extension client -------------------------------------------------------------

    @Test
    void theExtensionIsPreRegisteredAndCappedToItsOwnScopes() throws Exception {
        verifier = verifier();
        String info = infoUrl("scisketch-extension", EXT_REDIRECT, "profile:read sketch:write", challenge(verifier));
        JsonNode res = JSON.readTree(mvc.perform(get(info).cookie(asU1())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(res.at("/client/verified").asBoolean()).isTrue();
        assertThat(res.get("scopes")).hasSize(1);
        assertThat(res.at("/scopes/0/scope").asText()).isEqualTo("profile:read");

        String redirect = approve("scisketch-extension", EXT_REDIRECT, "profile:read sketch:write", List.of("profile:read"));
        JsonNode t = exchange("scisketch-extension", redirect, EXT_REDIRECT);
        assertThat(t.get("scope").asText()).isEqualTo("profile:read");

        // Only its registered redirect works.
        mvc.perform(get(infoUrl("scisketch-extension", "https://attacker.chromiumapp.org/cb", "profile:read", challenge(verifier))).cookie(asU1()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theExtensionMayCallMcpFromItsOwnBrowserOriginButNoOtherBrowserOriginMay() throws Exception {
        String client = registerClaude();
        String access = exchange(client, approve(client, CLAUDE_REDIRECT, "profile:read", List.of("profile:read")), CLAUDE_REDIRECT)
                .get("access_token").asText();
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}";
        java.util.function.Function<String, Integer> callFrom = origin -> {
            try {
                var req = post("/mcp").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON).content(body);
                return mvc.perform(origin == null ? req : req.header("Origin", origin)).andReturn().getResponse().getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };
        // A browser extension sends Origin: chrome-extension://<its id>. Only the configured one is trusted.
        assertThat(callFrom.apply("chrome-extension://extidextidextidextidextidextidex")).isEqualTo(200);
        assertThat(callFrom.apply("chrome-extension://someotherextensionidxxxxxxxxxx")).isEqualTo(403);
        assertThat(callFrom.apply("https://evil.example")).isEqualTo(403);
        assertThat(callFrom.apply(null)).isEqualTo(200);   // non-browser clients (Claude, curl) send no Origin
    }

    @Test
    void loopbackRedirectsMatchOnAnyPort() throws Exception {
        JsonNode c = register("Claude Code", "[\"http://localhost/callback\"]");
        String client = c.get("client_id").asText();
        mvc.perform(get(infoUrl(client, "http://localhost:54321/callback", "profile:read", challenge(verifier()))).cookie(asU1()))
                .andExpect(status().isOk());
        mvc.perform(get(infoUrl(client, "http://localhost:54321/other", "profile:read", challenge(verifier()))).cookie(asU1()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pkceMatchesTheRfc7636TestVector() {
        assertThat(Pkce.s256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")).isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
        assertThat(Pkce.verify("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")).isTrue();
        assertThat(Pkce.verify("short", "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")).isFalse();
    }

    // ---- helpers -----------------------------------------------------------------------------------

    /** The PKCE verifier of the flow under test (one flow per test method). */
    private String verifier;

    private static String verifier() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String challenge(String v) { return Pkce.s256(v); }

    /** MockMvc encodes the URL template itself; encoding here too would double-encode every value. */
    private static String enc(String s) { return s; }

    private JsonNode register(String name, String redirectUrisJson) throws Exception {
        String res = mvc.perform(post("/oauth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"client_name\":\"" + name + "\",\"redirect_uris\":" + redirectUrisJson + "}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(res);
    }

    private String registerClaude() throws Exception {
        return register("Claude", "[\"" + CLAUDE_REDIRECT + "\"]").get("client_id").asText();
    }

    private String infoUrl(String client, String redirect, String scope, String challenge) {
        return "/oauth/v1/authorize-info?client_id=" + client + "&redirect_uri=" + enc(redirect) + "&response_type=code&scope=" + enc(scope)
                + "&code_challenge=" + challenge + "&code_challenge_method=S256&state=xyz&resource=" + enc(RESOURCE);
    }

    private Map<String, Object> decision(String client, String redirect, String scope, String challenge, String decision,
            List<String> chosen, String orgId) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clientId", client);
        m.put("redirectUri", redirect);
        m.put("scope", scope);
        m.put("responseType", "code");
        m.put("codeChallenge", challenge);
        m.put("codeChallengeMethod", "S256");
        m.put("state", "xyz");
        m.put("resource", RESOURCE);
        m.put("decision", decision);
        m.put("scopes", chosen);
        m.put("orgId", orgId);
        return m;
    }

    private JsonNode postJson(String path, Map<String, Object> body) throws Exception {
        return JSON.readTree(mvc.perform(post(path).cookie(asU1()).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** The user approves; returns the URL the app is sent back to. Starts a fresh PKCE verifier. */
    private String approve(String client, String redirect, String scope, List<String> chosen) throws Exception {
        verifier = verifier();
        return postJson("/oauth/v1/authorize", decision(client, redirect, scope, challenge(verifier), "allow", chosen, id("org")))
                .get("redirectTo").asText();
    }

    private static String codeOf(String redirectUrl) {
        return UriComponentsBuilder.fromUriString(redirectUrl).build().getQueryParams().getFirst("code");
    }

    private JsonNode exchange(String client, String redirectUrl, String redirectUri) throws Exception {
        return tokenOk(client, codeOf(redirectUrl), redirectUri, verifier);
    }

    private JsonNode tokenOk(String client, String code, String redirectUri, String verifier) throws Exception {
        return JSON.readTree(mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "authorization_code").param("client_id", client).param("code", code)
                        .param("redirect_uri", redirectUri).param("code_verifier", verifier).param("resource", RESOURCE))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String tokenError(String client, String code, String redirectUri, String verifier) throws Exception {
        return JSON.readTree(mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "authorization_code").param("client_id", client).param("code", code)
                        .param("redirect_uri", redirectUri).param("code_verifier", verifier))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString()).get("error").asText();
    }

    private JsonNode refresh(String client, String refreshToken) throws Exception {
        return JSON.readTree(mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token").param("client_id", client).param("refresh_token", refreshToken))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String refreshError(String client, String refreshToken) throws Exception {
        return JSON.readTree(mvc.perform(post("/oauth/token").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token").param("client_id", client).param("refresh_token", refreshToken))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString()).get("error").asText();
    }

    private int mcpStatus(String access) throws Exception {
        return mvc.perform(post("/mcp").header("Authorization", "Bearer " + access).contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")).andReturn().getResponse().getStatus();
    }

    private JsonNode rpc(String secret, String method, String paramsJson) throws Exception {
        String msg = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + paramsJson + "}";
        return JSON.readTree(mvc.perform(post("/mcp").header("Authorization", "Bearer " + secret)
                        .contentType(MediaType.APPLICATION_JSON).content(msg))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private List<String> toolNames(String secret) throws Exception {
        List<String> names = new ArrayList<>();
        rpc(secret, "tools/list", "{}").at("/result/tools").forEach(t -> names.add(t.get("name").asText()));
        return names;
    }
}
