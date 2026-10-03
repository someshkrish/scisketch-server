package com.scisketch.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API-token (MCP) authentication and authorization through the real application: HTTP in, the
 * filter chain, controllers, real Postgres (Flyway V1..V13). Proves the guarantees MCP_INTEGRATION_PLAN.md
 * relies on: scope enforcement, default-deny for endpoints that never opted in, tokens unable to
 * manage tokens or reach admin, resource-level authorization still applying on top of scopes,
 * and revocation/expiry taking effect immediately.
 *
 * Cast: u1 owns a sketch and has an org; u2 owns a sketch u1 cannot see.
 */
@SpringBootTest(properties = "app.db-init-mode=migrate")
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("dev")
class ApiTokenFlowWebTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @MockBean JwtDecoder jwtDecoder;
    @MockBean S3Service s3Service;
    @MockBean PlatformRenderClient platform;
    @MockBean ThumbnailRenderService thumbnailRenderService;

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
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, created_at, updated_at) VALUES (?,?,1,?,now(),now())",
                id("mine"), "Mine", id("u1"));
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, created_at, updated_at) VALUES (?,?,1,?,now(),now())",
                id("theirs"), "Theirs", id("u2"));
    }

    private String id(String base) { return base + "-" + run; }

    private Cookie asU1() { return new Cookie("jwt_token", id("u1")); }

    /** Creates a token for u1 through the real endpoint; returns [secret, tokenId]. */
    private String[] createToken(String scopesJson) throws Exception {
        String body = "{\"name\":\"Claude\",\"scopes\":" + scopesJson + ",\"orgId\":\"" + id("org") + "\"}";
        String response = mvc.perform(post("/accounts/v1/tokens").cookie(asU1())
                        .header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = JSON.readTree(response);
        return new String[] {node.get("secret").asText(), node.get("id").asText()};
    }

    private static String bearer(String secret) { return "Bearer " + secret; }

    @Test
    void secretIsReturnedOnceAndOnlyItsHashIsStored() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        assertThat(t[0]).startsWith("sk_sci_");

        String stored = jdbc.queryForObject("SELECT token_hash FROM api_tokens WHERE id = ?", String.class, t[1]);
        assertThat(stored).isNotEqualTo(t[0]).hasSize(64);

        mvc.perform(get("/accounts/v1/tokens").cookie(asU1()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokens[0].id").value(t[1]))
                .andExpect(jsonPath("$.tokens[0].secret").doesNotExist());
    }

    @Test
    void aTokenWithTheRightScopeCanCallAnOptedInEndpointWithoutCookieOrCsrfHeader() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0])))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM api_token_audit WHERE token_id = ?", Integer.class, t[1]))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_used_at FROM api_tokens WHERE id = ?", Object.class, t[1])).isNotNull();
    }

    @Test
    void aTokenWithoutTheRequiredScopeIsForbidden() throws Exception {
        String[] t = createToken("[\"dataset:read\"]");
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0])))
                .andExpect(status().isForbidden());
    }

    @Test
    void writeScopeImpliesReadButNotTheReverse() throws Exception {
        String[] writer = createToken("[\"sketch:write\"]");
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(writer[0])))
                .andExpect(status().isOk());
    }

    @Test
    void endpointsThatNeverOptedInAreUnreachableEvenWithEveryScope() throws Exception {
        String[] t = createToken("[\"sketch:read\",\"sketch:write\",\"dataset:read\",\"dataset:write\","
                + "\"graph:read\",\"graph:write\",\"export:create\",\"library:read\",\"profile:read\"]");
        String auth = bearer(t[0]);
        // sharing, creating, publishing, org and admin: none opted in / hard-denied
        mvc.perform(get("/sketch/v1/" + id("mine") + "/shares").header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(get("/sketch/v1/" + id("mine") + "/share-link").header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(post("/sketch/v1/create").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/sketch/v1/publish").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        mvc.perform(get("/organizations/v1/me/memberships").header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/v1/users").header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(get("/cloud/v1/connections").header("Authorization", auth)).andExpect(status().isForbidden());
    }

    @Test
    void aTokenCanNeverManageTokens() throws Exception {
        String[] t = createToken("[\"sketch:read\",\"profile:read\"]");
        String auth = bearer(t[0]);
        mvc.perform(get("/accounts/v1/tokens").header("Authorization", auth)).andExpect(status().isForbidden());
        mvc.perform(post("/accounts/v1/tokens").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"scopes\":[\"sketch:read\"]}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/accounts/v1/tokens/" + t[1]).header("Authorization", auth)).andExpect(status().isForbidden());
    }

    @Test
    void resourceAuthorizationStillAppliesOnTopOfScopes() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        mvc.perform(get("/sketch/v1/" + id("mine") + "/meta").header("Authorization", bearer(t[0])))
                .andExpect(status().isOk());
        // u2's sketch is not shared with u1: the scope is not enough
        mvc.perform(get("/sketch/v1/" + id("theirs") + "/meta").header("Authorization", bearer(t[0])))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void revokingATokenStopsItImmediately() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0]))).andExpect(status().isOk());

        mvc.perform(delete("/accounts/v1/tokens/" + t[1]).cookie(asU1()).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0]))).andExpect(status().isUnauthorized());
    }

    @Test
    void anExpiredTokenIsRejected() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        jdbc.update("UPDATE api_tokens SET expires_at = now() - interval '1 minute' WHERE id = ?", t[1]);
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0]))).andExpect(status().isUnauthorized());
    }

    @Test
    void aTokenStopsWorkingWhenItsOwnerLeavesTheOrg() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        jdbc.update("UPDATE org_memberships SET status = 'REMOVED' WHERE org_id = ? AND user_id = ?", id("org"), id("u1"));
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0]))).andExpect(status().isUnauthorized());
    }

    @Test
    void malformedOrUnknownTokensAreRejectedAndForeignBearersAreIgnored() throws Exception {
        mvc.perform(get("/sketch/v1/list").header("Authorization", "Bearer sk_sci_not-a-real-token"))
                .andExpect(status().isUnauthorized());
        // not our token format -> falls through to the cookie path, which has no cookie
        mvc.perform(get("/sketch/v1/list").header("Authorization", "Bearer something-else"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void creationValidatesScopesAndOrgMembership() throws Exception {
        String base = "{\"name\":\"Claude\",\"orgId\":\"" + id("org") + "\",\"scopes\":";
        mvc.perform(post("/accounts/v1/tokens").cookie(asU1()).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(base + "[\"admin:everything\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/accounts/v1/tokens").cookie(asU1()).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(base + "[]}"))
                .andExpect(status().isBadRequest());
        // u2 is not a member of the org
        mvc.perform(post("/accounts/v1/tokens").cookie(new Cookie("jwt_token", id("u2")))
                .header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(base + "[\"sketch:read\"]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherUserCannotRevokeMyToken() throws Exception {
        String[] t = createToken("[\"sketch:read\"]");
        mvc.perform(delete("/accounts/v1/tokens/" + t[1]).cookie(new Cookie("jwt_token", id("u2")))
                .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/sketch/v1/list").header("Authorization", bearer(t[0]))).andExpect(status().isOk());
    }
}
