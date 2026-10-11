package com.scisketch.render;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.service.PlatformRenderClient;
import com.scisketch.render.service.S3Service;
import com.scisketch.render.service.ThumbnailRenderService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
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
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Revisions end to end against a real Postgres (the migrations really run): the editor's REST endpoints, their
 * privacy, lineage, delete and cap rules, and the MCP tools (scopes, key-name labelling, restore).
 */
@SpringBootTest(properties = "app.db-init-mode=migrate")
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("dev")
class RevisionWebTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.scisketch.render.service.SketchContent sketchContent;
    @Autowired com.scisketch.render.repository.SketchRepository sketchRepository;
    @Autowired org.springframework.transaction.PlatformTransactionManager txManager;

    @MockBean JwtDecoder jwtDecoder;
    @MockBean S3Service s3Service;
    @MockBean PlatformRenderClient platform;
    @MockBean ThumbnailRenderService thumbnailRenderService;
    @MockBean com.scisketch.render.service.PdbRcsbClient rcsb;
    @MockBean com.scisketch.render.service.PdbMetadataService pdbMetadata;

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private String run;
    private String livePath;

    private static final String SCENE = """
            {"name":"Mine","width":960,"height":672,"layers":[{"id":"s1","title":"Intro","sceneGraph":{"root":"root","nodes":{
              "root":{"id":"root","type":"root","children":["t1"]},
              "t1":{"id":"t1","type":"text","text":"first version"}}}}]}""";

    @BeforeEach
    void setUp() {
        run = UUID.randomUUID().toString().substring(0, 8);
        when(jwtDecoder.decode(anyString())).thenAnswer(inv -> {
            String token = inv.getArgument(0);   // the cookie value IS the user id
            return Jwt.withTokenValue(token).header("alg", "none").claim("userId", token).claim("sessionVersion", 1)
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        });
        doAnswer(inv -> { objects.put(inv.getArgument(1), inv.getArgument(2)); return null; })
                .when(s3Service).uploadBytes(anyString(), anyString(), any(byte[].class), anyString());
        doAnswer(inv -> { objects.remove((String) inv.getArgument(1)); return null; })
                .when(s3Service).deleteFile(anyString(), anyString());
        when(s3Service.downloadFile(anyString(), anyString())).thenAnswer(inv -> {
            byte[] b = objects.get(inv.getArgument(1));
            return new ByteArrayInputStream(b == null ? new byte[0] : b);
        });
        for (String u : new String[] {"u1", "u2"}) {
            String id = u + "-" + run;
            jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) VALUES (?,?,?,now(),now())", id, id + "@x.io", "User " + u);
            jdbc.update("INSERT INTO user_session_state (user_id, session_version) VALUES (?, 1)", id);
        }
        jdbc.update("INSERT INTO organizations (id, name, created_at) VALUES (?, 'Lab', now())", id("org"));
        jdbc.update("INSERT INTO org_memberships (id, org_id, user_id, is_home_org, role, status, joined_at) "
                + "VALUES (?,?,?,false,'OWNER','ACTIVE',now())", UUID.randomUUID().toString(), id("org"), id("u1"));

        livePath = "scene/" + run + ".json";
        objects.put(livePath, SCENE.getBytes());
        jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, content_type, is_public, created_at, updated_at) "
                + "VALUES (?,?,'SKETCH','protein-assets',?,0.1,'application/json',false,now(),now())", id("scene"), id("u1"), livePath);
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, org_id, file_id, created_at, updated_at) VALUES (?,?,1,?,?,?,now(),now())",
                id("mine"), "Mine", id("u1"), id("org"), id("scene"));
    }

    private String id(String base) { return base + "-" + run; }

    private Cookie as(String user) { return new Cookie("jwt_token", id(user)); }

    private String path(String suffix) { return "/sketch/v1/" + id("mine") + "/revisions" + suffix; }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, Cookie who, String body) {
        return b.cookie(who).header("X-Requested-With", "XMLHttpRequest").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private JsonNode body(MvcResult r) throws Exception { return JSON.readTree(r.getResponse().getContentAsString()); }

    private JsonNode save(String name) throws Exception {
        MvcResult r = mvc.perform(json(post(path("")), as("u1"), "{\"name\":\"" + name + "\"}")).andExpect(status().isCreated()).andReturn();
        return body(r);
    }

    private JsonNode list() throws Exception {
        return body(mvc.perform(get(path("")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk()).andReturn());
    }

    private JsonNode find(JsonNode listing, String revisionId) {
        for (JsonNode r : listing.get("revisions")) if (r.get("id").asText().equals(revisionId)) return r;
        return null;
    }

    private void setLive(String text) { objects.put(livePath, SCENE.replace("first version", text).getBytes()); }

    private String liveText() throws Exception {
        return JSON.readTree(objects.get(livePath)).at("/layers/0/sceneGraph/nodes/t1/text").asText();
    }

    // ---- save / list ---------------------------------------------------------------------------

    @Test
    void savingARevisionSnapshotsTheSketchAndItBecomesTheBase() throws Exception {
        JsonNode a = save("First draft");
        assertThat(a.get("name").asText()).isEqualTo("First draft");
        assertThat(a.get("parentId").isNull()).isTrue();
        assertThat(a.get("slideCount").asInt()).isEqualTo(1);
        assertThat(a.get("source").asText()).isEqualTo("UI");
        assertThat(a.get("isFinal").asBoolean()).isFalse();

        JsonNode listing = list();
        assertThat(listing.get("revisions")).hasSize(1);
        assertThat(listing.get("baseRevisionId").asText()).isEqualTo(a.get("id").asText());
        assertThat(listing.get("cap").asInt()).isEqualTo(100);
        assertThat(listing.get("totalMb").asDouble()).isGreaterThan(0);
        // the snapshot is a REVISION file owned by the saver
        assertThat(jdbc.queryForObject("SELECT count(*) FROM files WHERE category = 'REVISION' AND user_id = ?", Integer.class, id("u1"))).isEqualTo(1);
    }

    @Test
    void aRevisionKeepsTheDocumentAsItWasEvenAfterTheSketchChanges() throws Exception {
        JsonNode a = save("Before");
        setLive("changed later");
        MvcResult r = mvc.perform(json(post(path("/" + a.get("id").asText() + "/restore")), as("u1"), "{}")).andExpect(status().isOk()).andReturn();
        assertThat(body(r).at("/layers/0/sceneGraph/nodes/t1/text").asText()).isEqualTo("first version");
    }

    // ---- lineage ---------------------------------------------------------------------------------

    @Test
    void aRevisionSavedAfterRestoringAnOlderOneIsBasedOnThatOne() throws Exception {
        JsonNode a = save("A");
        JsonNode b = save("B");
        assertThat(b.get("parentId").asText()).isEqualTo(a.get("id").asText());

        mvc.perform(json(post(path("/" + a.get("id").asText() + "/restore")), as("u1"), "{}")).andExpect(status().isOk());
        assertThat(list().get("baseRevisionId").asText()).isEqualTo(a.get("id").asText());

        JsonNode c = save("C");
        assertThat(c.get("parentId").asText()).as("C descends from A, not B").isEqualTo(a.get("id").asText());
    }

    @Test
    void deletingARevisionPointsItsChildrenAndTheBaseAtItsParent() throws Exception {
        JsonNode a = save("A");
        JsonNode b = save("B");
        JsonNode c = save("C");
        String bPath = jdbc.queryForObject("SELECT f.path FROM sketch_revisions r JOIN files f ON f.id = r.file_id WHERE r.id = ?", String.class, b.get("id").asText());
        mvc.perform(post(path("/" + a.get("id").asText() + "/restore")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk());
        mvc.perform(post(path("/" + b.get("id").asText() + "/restore")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk());

        mvc.perform(delete(path("/" + b.get("id").asText())).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isNoContent());

        JsonNode after = list();
        assertThat(find(after, b.get("id").asText())).isNull();
        assertThat(find(after, c.get("id").asText()).get("parentId").asText()).isEqualTo(a.get("id").asText());
        assertThat(after.get("baseRevisionId").asText()).as("the base was B, so it moves to B's parent").isEqualTo(a.get("id").asText());
        assertThat(objects).as("B's snapshot file is gone").doesNotContainKey(bPath);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM files WHERE path = ?", Integer.class, bPath)).isZero();
    }

    @Test
    void bulkDeleteRemovesWhatItCanAndReportsWhatItCannot() throws Exception {
        JsonNode a = save("A");
        JsonNode b = save("B");
        JsonNode c = save("C");
        jdbc.update("UPDATE sketch_revisions SET is_final = true WHERE id = ?", b.get("id").asText());

        MvcResult r = mvc.perform(json(post(path("/delete")), as("u1"),
                "{\"ids\":[\"" + a.get("id").asText() + "\",\"" + b.get("id").asText() + "\",\"nope\"]}")).andExpect(status().isOk()).andReturn();
        JsonNode result = body(r);
        assertThat(result.get("deleted")).extracting(JsonNode::asText).containsExactly(a.get("id").asText());
        assertThat(result.get("skipped")).extracting(n -> n.get("id").asText() + ":" + n.get("code").asText())
                .containsExactlyInAnyOrder(b.get("id").asText() + ":REVISION_IS_FINAL", "nope:NOT_FOUND");
        assertThat(list().get("revisions")).hasSize(2);
        assertThat(find(list(), b.get("id").asText()).get("parentId").isNull()).as("B's parent A was deleted, so B now starts the chain").isTrue();
        assertThat(find(list(), c.get("id").asText())).isNotNull();
    }

    @Test
    void theFinalRevisionCannotBeDeletedAlone() throws Exception {
        JsonNode a = save("A");
        jdbc.update("UPDATE sketch_revisions SET is_final = true WHERE id = ?", a.get("id").asText());
        MvcResult r = mvc.perform(delete(path("/" + a.get("id").asText())).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isConflict()).andReturn();
        assertThat(body(r).get("code").asText()).isEqualTo("REVISION_IS_FINAL");
    }

    @Test
    void renamingChangesOnlyTheName() throws Exception {
        JsonNode a = save("Old");
        MvcResult r = mvc.perform(json(patch(path("/" + a.get("id").asText())), as("u1"), "{\"name\":\"  New name  \"}")).andExpect(status().isOk()).andReturn();
        assertThat(body(r).get("name").asText()).isEqualTo("New name");
        assertThat(body(r).get("contentHash").asText()).isEqualTo(a.get("contentHash").asText());
    }

    // ---- rules -------------------------------------------------------------------------------------

    @Test
    void namesAreRequiredAndLimited() throws Exception {
        MvcResult blank = mvc.perform(json(post(path("")), as("u1"), "{\"name\":\"   \"}")).andExpect(status().isBadRequest()).andReturn();
        assertThat(body(blank).get("code").asText()).isEqualTo("NAME_REQUIRED");
        MvcResult tooLong = mvc.perform(json(post(path("")), as("u1"), "{\"name\":\"" + "x".repeat(81) + "\"}")).andExpect(status().isBadRequest()).andReturn();
        assertThat(body(tooLong).get("code").asText()).isEqualTo("NAME_TOO_LONG");
        mvc.perform(json(post(path("")), as("u1"), "{\"name\":\"" + "x".repeat(80) + "\"}")).andExpect(status().isCreated());
    }

    @Test
    void theCapIsEnforcedPerUserPerSketch() throws Exception {
        save("first");
        String fileId = jdbc.queryForObject("SELECT file_id FROM sketch_revisions LIMIT 1", String.class);
        for (int i = 1; i < 100; i++) {
            jdbc.update("INSERT INTO sketch_revisions (id, sketch_id, user_id, name, file_id, content_hash, slide_count, source, is_final, created_at) "
                    + "VALUES (?,?,?,?,?,'h',1,'UI',false,now())", UUID.randomUUID().toString(), id("mine"), id("u1"), "r" + i, fileId);
        }
        MvcResult r = mvc.perform(json(post(path("")), as("u1"), "{\"name\":\"one too many\"}")).andExpect(status().isConflict()).andReturn();
        assertThat(body(r).get("code").asText()).isEqualTo("REVISION_LIMIT");
    }

    @Test
    void onlyIllustrationsHaveRevisions() throws Exception {
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, created_at, updated_at) VALUES (?,?,3,?,now(),now())", id("poster"), "P", id("u1"));
        MvcResult r = mvc.perform(json(post("/sketch/v1/" + id("poster") + "/revisions"), as("u1"), "{\"name\":\"x\"}")).andExpect(status().isBadRequest()).andReturn();
        assertThat(body(r).get("code").asText()).isEqualTo("NOT_AN_ILLUSTRATION");
    }

    @Test
    void aSketchWithNothingSavedYetCannotBeSnapshotted() throws Exception {
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, created_at, updated_at) VALUES (?,?,1,?,now(),now())", id("empty"), "E", id("u1"));
        MvcResult r = mvc.perform(json(post("/sketch/v1/" + id("empty") + "/revisions"), as("u1"), "{\"name\":\"x\"}")).andExpect(status().isConflict()).andReturn();
        assertThat(body(r).get("code").asText()).isEqualTo("NOTHING_SAVED");
    }

    // ---- privacy -------------------------------------------------------------------------------------

    @Test
    void revisionsArePrivateToTheirOwnerEvenAmongEditors() throws Exception {
        JsonNode a = save("Mine only");
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) "
                + "VALUES (?,?,?, 'EDIT', ?, now())", UUID.randomUUID().toString(), id("mine"), id("u2"), id("u1"));

        MvcResult theirs = mvc.perform(get(path("")).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk()).andReturn();
        assertThat(body(theirs).get("revisions")).isEmpty();
        mvc.perform(post(path("/" + a.get("id").asText() + "/restore")).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isNotFound());
        mvc.perform(delete(path("/" + a.get("id").asText())).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isNotFound());
        assertThat(list().get("revisions")).as("still there for the owner").hasSize(1);

        // and an editor's own revisions are theirs alone
        mvc.perform(json(post(path("")), as("u2"), "{\"name\":\"u2's\"}")).andExpect(status().isCreated());
        assertThat(list().get("revisions")).hasSize(1);
    }

    @Test
    void aViewerCannotSeeOrSaveRevisions() throws Exception {
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) "
                + "VALUES (?,?,?, 'VIEW', ?, now())", UUID.randomUUID().toString(), id("mine"), id("u2"), id("u1"));
        mvc.perform(get(path("")).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().is4xxClientError());
        mvc.perform(json(post(path("")), as("u2"), "{\"name\":\"x\"}")).andExpect(status().is4xxClientError());
    }

    @Test
    void apiTokensCannotReachTheEditorEndpoints() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\",\"sketch:delete\"]");
        mvc.perform(get(path("")).header("Authorization", "Bearer " + secret)).andExpect(status().isForbidden());
        mvc.perform(post(path("")).header("Authorization", "Bearer " + secret).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void deletingTheSketchDeletesItsSnapshotFiles() throws Exception {
        JsonNode a = save("A");
        String snapshotPath = jdbc.queryForObject("SELECT f.path FROM sketch_revisions r JOIN files f ON f.id = r.file_id WHERE r.id = ?", String.class, a.get("id").asText());
        assertThat(objects).containsKey(snapshotPath);
        mvc.perform(delete("/sketch/v1/" + id("mine")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sketch_revisions WHERE sketch_id = ?", Integer.class, id("mine"))).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM files WHERE path = ?", Integer.class, snapshotPath)).isZero();
        assertThat(objects).doesNotContainKey(snapshotPath);
    }

    // ---- MCP -------------------------------------------------------------------------------------------

    private String createToken(String scopesJson) throws Exception {
        String body = "{\"name\":\"Claude laptop\",\"scopes\":" + scopesJson + ",\"orgId\":\"" + id("org") + "\"}";
        String response = mvc.perform(post("/accounts/v1/tokens").cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(response).get("secret").asText();
    }

    private JsonNode rpc(String secret, String method, String paramsJson) throws Exception {
        String msg = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + paramsJson + "}";
        String res = mvc.perform(post("/mcp").header("Authorization", "Bearer " + secret).contentType(MediaType.APPLICATION_JSON).content(msg))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JSON.readTree(res);
    }

    private JsonNode call(String secret, String tool, String argsJson) throws Exception {
        return rpc(secret, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + argsJson + "}");
    }

    private JsonNode ok(String secret, String tool, String argsJson) throws Exception {
        JsonNode r = call(secret, tool, argsJson);
        assertThat(r.at("/result/isError").asBoolean()).as(r.toString()).isFalse();
        return JSON.readTree(r.at("/result/content/0/text").asText());
    }

    private String err(String secret, String tool, String argsJson) throws Exception {
        JsonNode r = call(secret, tool, argsJson);
        assertThat(r.at("/result/isError").asBoolean()).as(r.toString()).isTrue();
        return r.at("/result/content/0/text").asText();
    }

    private static String q(String s) { return JSON.valueToTree(s).toString(); }

    private List<String> toolNames(String secret) throws Exception {
        return rpc(secret, "tools/list", "{}").at("/result/tools").findValuesAsText("name");
    }

    @Test
    void theRevisionToolsAppearOnlyWithTheRightScopes() throws Exception {
        assertThat(toolNames(createToken("[\"sketch:read\"]"))).contains("list_revisions").doesNotContain("create_revision", "restore_revision", "delete_revision");
        assertThat(toolNames(createToken("[\"sketch:write\"]"))).contains("list_revisions", "create_revision", "restore_revision").doesNotContain("delete_revision");
        assertThat(toolNames(createToken("[\"sketch:write\",\"sketch:delete\"]"))).contains("delete_revision");
    }

    @Test
    void anAgentSavesRevisionsLabelledWithItsKeyNameAndTheUserSeesThemToo() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode created = ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":\"Before restyle\"}");
        assertThat(created.get("source").asText()).isEqualTo("MCP");
        assertThat(created.get("savedBy").asText()).isEqualTo("Claude laptop");

        JsonNode agentList = ok(secret, "list_revisions", "{\"sketchId\":" + q(id("mine")) + "}");
        assertThat(agentList.get("revisions")).hasSize(1);
        assertThat(agentList.get("baseRevisionId").asText()).isEqualTo(created.get("id").asText());

        JsonNode inEditor = list();   // same user, so the same revisions in the History panel
        assertThat(inEditor.get("revisions")).hasSize(1);
        assertThat(inEditor.get("revisions").get(0).get("sourceLabel").asText()).isEqualTo("Claude laptop");
    }

    @Test
    void restoringCreatesNothingMovesTheBaseAndKeepsTheSketchNameWhenTheCurrentContentIsSaved() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode first = ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":\"Good one\"}");
        setLive("someone broke it");
        JsonNode second = newRevisionViaMcp(secret, "Broken but saved");
        jdbc.update("UPDATE sketches SET name = 'Renamed since' WHERE id = ?", id("mine"));
        String etag = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}").get("etag").asText();

        JsonNode restored = ok(secret, "restore_revision", "{\"sketchId\":" + q(id("mine")) + ",\"etag\":" + q(etag)
                + ",\"revisionId\":" + q(first.get("id").asText()) + "}");

        assertThat(liveText()).isEqualTo("first version");
        assertThat(restored.get("etag").asText()).isNotEqualTo(etag);
        assertThat(restored.has("savedBeforeRestore")).as("restoring no longer saves anything by itself").isFalse();

        JsonNode after = list();
        assertThat(after.get("revisions")).as("no extra revision").hasSize(2);
        assertThat(after.get("baseRevisionId").asText()).isEqualTo(first.get("id").asText());
        assertThat(after.get("currentRevisionId").asText()).as("the content now equals the restored revision").isEqualTo(first.get("id").asText());
        assertThat(second.get("id").asText()).isNotEqualTo(after.get("currentRevisionId").asText());
        assertThat(jdbc.queryForObject("SELECT name FROM sketches WHERE id = ?", String.class, id("mine"))).isEqualTo("Renamed since");
    }

    @Test
    void restoringRefusesToLoseContentThatNoRevisionHoldsUnlessToldTo() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode first = ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":\"Good one\"}");
        setLive("unsaved work");
        String etag = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}").get("etag").asText();
        String args = "{\"sketchId\":" + q(id("mine")) + ",\"etag\":" + q(etag) + ",\"revisionId\":" + q(first.get("id").asText());

        assertThat(err(secret, "restore_revision", args + "}")).contains("not saved as a revision", "create_revision");
        assertThat(liveText()).as("nothing changed").isEqualTo("unsaved work");
        assertThat(list().get("revisions")).hasSize(1);

        ok(secret, "restore_revision", args + ",\"discardCurrent\":\"yes\"}");
        assertThat(liveText()).isEqualTo("first version");
        assertThat(list().get("revisions")).as("still nothing created").hasSize(1);
    }

    @Test
    void whenSeveralRevisionsHoldTheSameContentTheOneWorkedOnIsCurrent() throws Exception {
        JsonNode a = save("A");
        JsonNode b = save("B");   // no change in between: identical to A
        assertThat(list().get("currentRevisionId").asText()).as("B is the base").isEqualTo(b.get("id").asText());
        mvc.perform(post(path("/" + a.get("id").asText() + "/restore")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk());
        assertThat(list().get("currentRevisionId").asText()).as("after restoring A, A is where the user is").isEqualTo(a.get("id").asText());
    }

    @Test
    void sameContentIsRecognisedWhateverTheWhitespaceKeyOrderOrDocumentName() throws Exception {
        JsonNode a = save("A");
        // the same drawing as compact JSON with its keys in another order and a different document name
        objects.put(livePath, ("{\"layers\":" + JSON.writeValueAsString(JSON.readTree(SCENE).get("layers"))
                + ",\"height\":672,\"width\":960,\"name\":\"Renamed in the editor\"}").getBytes());
        assertThat(list().get("currentRevisionId").asText()).isEqualTo(a.get("id").asText());
        setLive("really different");
        assertThat(list().get("currentRevisionId").isNull()).isTrue();
    }

    @Test
    void theListNamesTheRevisionThatEqualsTheCurrentContentOrNone() throws Exception {
        JsonNode a = save("A");
        assertThat(list().get("currentRevisionId").asText()).isEqualTo(a.get("id").asText());
        setLive("changed over A");
        JsonNode over = list();
        assertThat(over.get("currentRevisionId").isNull()).as("changes over a revision: nothing equals the content").isTrue();
        assertThat(over.get("baseRevisionId").asText()).as("but it is based on A").isEqualTo(a.get("id").asText());
        JsonNode b = save("B");
        assertThat(b.get("parentId").asText()).isEqualTo(a.get("id").asText());
        assertThat(list().get("currentRevisionId").asText()).isEqualTo(b.get("id").asText());
    }

    @Test
    void aStaleEtagRestoresNothingAndSavesNothing() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode first = ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":\"Good one\"}");
        setLive("user edited meanwhile");
        String message = err(secret, "restore_revision", "{\"sketchId\":" + q(id("mine")) + ",\"etag\":\"0000000000000000\""
                + ",\"revisionId\":" + q(first.get("id").asText()) + "}");
        assertThat(message).contains("changed since you read it");
        assertThat(liveText()).isEqualTo("user edited meanwhile");
        assertThat(list().get("revisions")).as("no safety copy was made for a refused restore").hasSize(1);
    }

    @Test
    void deletingNeedsTheExactNameAndSparesTheFinalRevision() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\",\"sketch:delete\"]");
        JsonNode a = ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":\"Keep me\"}");
        assertThat(err(secret, "delete_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":" + q(a.get("id").asText()) + ",\"confirmName\":\"keep me\"}"))
                .contains("doesn't match");
        assertThat(list().get("revisions")).hasSize(1);

        jdbc.update("UPDATE sketch_revisions SET is_final = true WHERE id = ?", a.get("id").asText());
        assertThat(err(secret, "delete_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":" + q(a.get("id").asText()) + ",\"confirmName\":\"Keep me\"}"))
                .contains("final");
        jdbc.update("UPDATE sketch_revisions SET is_final = false WHERE id = ?", a.get("id").asText());
        ok(secret, "delete_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":" + q(a.get("id").asText()) + ",\"confirmName\":\"Keep me\"}");
        assertThat(list().get("revisions")).isEmpty();
    }

    @Test
    void anotherUsersSketchRevisionsAreNotReachableByIdThroughMcpEither() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, created_at, updated_at) VALUES (?,?,1,?,now(),now())", id("theirs"), "Theirs", id("u2"));
        assertThat(call(secret, "list_revisions", "{\"sketchId\":" + q(id("theirs")) + "}").at("/result/isError").asBoolean()).isTrue();
    }

    // ---- compare / render --------------------------------------------------------------------------------

    private JsonNode newRevisionViaMcp(String secret, String name) throws Exception {
        return ok(secret, "create_revision", "{\"sketchId\":" + q(id("mine")) + ",\"name\":" + q(name) + "}");
    }

    @Test
    void compareRevisionsReturnsTheDifferenceAsAnAttachedDiffFile() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode a = newRevisionViaMcp(secret, "Before");
        setLive("second version");
        JsonNode b = newRevisionViaMcp(secret, "After");

        JsonNode r = call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":" + q(a.get("id").asText())
                + ",\"revisionB\":" + q(b.get("id").asText()) + "}");
        assertThat(r.at("/result/isError").asBoolean()).as(r.toString()).isFalse();
        JsonNode resource = r.at("/result/content/0");
        assertThat(resource.get("type").asText()).isEqualTo("resource");
        assertThat(resource.at("/resource/uri").asText()).startsWith("scisketch://sketch/" + id("mine") + "/diff/").endsWith(".diff");
        assertThat(resource.at("/resource/mimeType").asText()).isEqualTo("text/x-diff");
        String diff = resource.at("/resource/text").asText();
        assertThat(diff).contains("--- rev:" + a.get("id").asText().substring(0, 8) + " \"Before\"", "+++ rev:" + b.get("id").asText().substring(0, 8) + " \"After\"")
                .contains("-  text: \"first version\"", "+  text: \"second version\"").contains("node t1 text");
        assertThat(r.at("/result/content/1/text").asText()).contains("1 lines added, 1 removed");
    }

    @Test
    void theEarlierSideDefaultsToWhatTheLaterRevisionWasBasedOn() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        newRevisionViaMcp(secret, "Before");
        setLive("second version");
        JsonNode b = newRevisionViaMcp(secret, "After");
        JsonNode r = call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionB\":" + q(b.get("id").asText()) + "}");
        assertThat(r.at("/result/content/0/resource/text").asText()).contains("-  text: \"first version\"", "+  text: \"second version\"");

        // a revision with no parent has nothing earlier to compare with
        String first = list().get("revisions").get(1).get("id").asText();
        assertThat(err(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionB\":" + q(first) + "}")).contains("nothing earlier");
    }

    @Test
    void currentStandsForTheSketchAsItIsNowAndTextFormatInlinesTheDiff() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode a = newRevisionViaMcp(secret, "Saved");
        setLive("edited since");
        JsonNode r = call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":" + q(a.get("id").asText())
                + ",\"revisionB\":\"current\",\"format\":\"text\"}");
        assertThat(r.at("/result/content")).hasSize(1);
        assertThat(r.at("/result/content/0/type").asText()).isEqualTo("text");
        assertThat(r.at("/result/content/0/text").asText()).contains("+++ rev:current", "-  text: \"first version\"", "+  text: \"edited since\"");
        // with no revisionB at all, current is the later side too
        JsonNode defaulted = call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":" + q(a.get("id").asText()) + "}");
        assertThat(defaulted.at("/result/content/0/resource/text").asText()).contains("+  text: \"edited since\"");
    }

    @Test
    void identicalRevisionsHaveNoDifferenceAndAnUnknownSlideIsRefused() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode a = newRevisionViaMcp(secret, "Saved");
        JsonNode same = call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":" + q(a.get("id").asText()) + ",\"revisionB\":\"current\"}");
        assertThat(same.at("/result/content/0/resource/text").asText()).isEmpty();
        assertThat(same.at("/result/content/1/text").asText()).startsWith("No differences");

        assertThat(err(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":" + q(a.get("id").asText())
                + ",\"revisionB\":\"current\",\"slideId\":\"nope\"}")).contains("isn't in either");
        assertThat(call(secret, "compare_revisions", "{\"sketchId\":" + q(id("mine")) + ",\"revisionA\":\"not valid!\",\"revisionB\":\"current\"}")
                .at("/result/isError").asBoolean()).isTrue();
    }

    @Test
    void renderRevisionDrawsTheOldContentNotTheCurrentOne() throws Exception {
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(new byte[] {1, 2, 3});
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode a = newRevisionViaMcp(secret, "Old look");
        setLive("new look");

        JsonNode r = call(secret, "render_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":" + q(a.get("id").asText()) + "}");
        assertThat(r.at("/result/content/0/type").asText()).isEqualTo("image");
        assertThat(r.at("/result/content/1/text").asText()).contains("revision \"Old look\"", "Intro");
        ArgumentCaptor<Map<String, Object>> doc = ArgumentCaptor.forClass(Map.class);
        verify(platform).renderSlide(doc.capture(), anyString(), anyDouble());
        assertThat(JSON.valueToTree(doc.getValue()).at("/layers/0/sceneGraph/nodes/t1/text").asText()).isEqualTo("first version");

        call(secret, "render_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":\"current\"}");
        ArgumentCaptor<Map<String, Object>> current = ArgumentCaptor.forClass(Map.class);
        org.mockito.Mockito.verify(platform, org.mockito.Mockito.times(2)).renderSlide(current.capture(), anyString(), anyDouble());
        assertThat(JSON.valueToTree(current.getAllValues().get(1)).at("/layers/0/sceneGraph/nodes/t1/text").asText()).isEqualTo("new look");

        assertThat(err(secret, "render_revision", "{\"sketchId\":" + q(id("mine")) + ",\"revisionId\":" + q(a.get("id").asText()) + ",\"slideId\":\"nope\"}"))
                .contains("Slide not found");
    }

    @Test
    void theHistoryPreviewEndpointServesAPngAndOnlyForTheOwnersRevisions() throws Exception {
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(new byte[] {9, 8, 7});
        JsonNode a = save("Preview me");
        mvc.perform(get(path("/" + a.get("id").asText() + "/render?slideIndex=0&dpi=72")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG)).andExpect(content().bytes(new byte[] {9, 8, 7}));

        MvcResult noSlide = mvc.perform(get(path("/" + a.get("id").asText() + "/render?slideIndex=5")).cookie(as("u1")).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNotFound()).andReturn();
        assertThat(body(noSlide).get("code").asText()).isEqualTo("SLIDE_NOT_FOUND");

        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) "
                + "VALUES (?,?,?, 'EDIT', ?, now())", UUID.randomUUID().toString(), id("mine"), id("u2"), id("u1"));
        mvc.perform(get(path("/" + a.get("id").asText() + "/render")).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isNotFound());
    }

    // ---- the final revision ------------------------------------------------------------------------------

    private void shareWith(String user, String permission) {
        jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) SELECT ?,?,?,now(),now() WHERE NOT EXISTS (SELECT 1 FROM users WHERE id = ?)",
                id(user), id(user) + "@x.io", user, id(user));
        jdbc.update("INSERT INTO user_session_state (user_id, session_version) SELECT ?, 1 WHERE NOT EXISTS (SELECT 1 FROM user_session_state WHERE user_id = ?)", id(user), id(user));
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) "
                + "VALUES (?,?,?,?,?, now())", UUID.randomUUID().toString(), id("mine"), id(user), permission, id("u1"));
    }

    private JsonNode setFinal(Cookie who, String revisionIdJson, int expectedStatus) throws Exception {
        MvcResult r = mvc.perform(json(put("/sketch/v1/" + id("mine") + "/final"), who, "{\"revisionId\":" + revisionIdJson + "}"))
                .andExpect(status().is(expectedStatus)).andReturn();
        return body(r);
    }

    private String sceneText(Cookie who) throws Exception {
        MvcResult r = mvc.perform(get("/sketch/v1/" + id("mine") + "/scenegraph").cookie(who).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isOk()).andReturn();
        return JSON.readTree(r.getResponse().getContentAsString()).at("/layers/0/sceneGraph/nodes/t1/text").asText();
    }

    @Test
    void viewersGetTheFinalRevisionWhileTheOwnerAndEditorsKeepTheLiveCopy() throws Exception {
        shareWith("u2", "VIEW");
        shareWith("u3", "EDIT");
        JsonNode a = save("Camera-ready");
        setLive("edited after");

        assertThat(sceneText(as("u2"))).as("no final yet: viewers see the live copy").isEqualTo("edited after");

        setFinal(as("u1"), q(a.get("id").asText()), 200);
        assertThat(sceneText(as("u2"))).as("viewer").isEqualTo("first version");
        assertThat(sceneText(as("u1"))).as("owner").isEqualTo("edited after");
        assertThat(sceneText(as("u3"))).as("editor").isEqualTo("edited after");

        setFinal(as("u1"), "null", 200);
        assertThat(sceneText(as("u2"))).as("cleared: viewers see the live copy again").isEqualTo("edited after");
    }

    @Test
    void onlyTheOwnerCanChooseOrClearTheFinalRevision() throws Exception {
        shareWith("u2", "EDIT");
        JsonNode a = save("A");
        assertThat(setFinal(as("u2"), q(a.get("id").asText()), 403).get("code").asText()).isEqualTo("OWNER_ONLY");
        assertThat(setFinal(as("u2"), "null", 403).get("code").asText()).isEqualTo("OWNER_ONLY");
        assertThat(list().get("canSetFinal").asBoolean()).isTrue();
        MvcResult theirs = mvc.perform(get(path("")).cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")).andExpect(status().isOk()).andReturn();
        assertThat(body(theirs).get("canSetFinal").asBoolean()).isFalse();
    }

    @Test
    void choosingANewFinalReplacesTheOldAndAnUnknownRevisionIsRefused() throws Exception {
        JsonNode a = save("A");
        JsonNode b = save("B");
        setFinal(as("u1"), q(a.get("id").asText()), 200);
        setFinal(as("u1"), q(b.get("id").asText()), 200);
        JsonNode listing = list();
        assertThat(find(listing, a.get("id").asText()).get("isFinal").asBoolean()).isFalse();
        assertThat(find(listing, b.get("id").asText()).get("isFinal").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM sketch_revisions WHERE sketch_id = ? AND is_final", Integer.class, id("mine"))).isEqualTo(1);

        assertThat(setFinal(as("u1"), "\"nope\"", 404).get("code").asText()).isEqualTo("NOT_FOUND");
        assertThat(list().get("revisions").findValuesAsText("isFinal")).as("a refused change leaves the final as it was").contains("true");
    }

    @Test
    void theListingSaysWhetherTheWorkingCopyStillMatchesTheFinal() throws Exception {
        JsonNode a = save("A");
        assertThat(list().get("liveMatchesFinal").isNull()).as("no final, nothing to match").isTrue();
        setFinal(as("u1"), q(a.get("id").asText()), 200);
        assertThat(list().get("liveMatchesFinal").asBoolean()).isTrue();
        setLive("moved on");
        assertThat(list().get("liveMatchesFinal").asBoolean()).isFalse();
    }

    @Test
    void whoReadsWhichDocumentIsDecidedInOnePlace() throws Exception {
        shareWith("u2", "VIEW");
        shareWith("u3", "EDIT");
        JsonNode a = save("Camera-ready");
        setLive("edited after");
        setFinal(as("u1"), q(a.get("id").asText()), 200);

        new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(status -> {
            var sketch = sketchRepository.findById(id("mine")).orElseThrow();
            String live = sketch.getFile().getId();
            String fin = jdbc.queryForObject("SELECT file_id FROM sketch_revisions WHERE id = ?", String.class, a.get("id").asText());
            assertThat(sketchContent.forReader(sketch, id("u2")).orElseThrow().getId()).as("viewer").isEqualTo(fin);
            assertThat(sketchContent.forReader(sketch, id("u1")).orElseThrow().getId()).as("owner").isEqualTo(live);
            assertThat(sketchContent.forReader(sketch, id("u3")).orElseThrow().getId()).as("editor").isEqualTo(live);
            assertThat(sketchContent.forPublish(sketch).orElseThrow().getId()).as("publishing").isEqualTo(fin);
            assertThat(sketchContent.live(sketch).orElseThrow().getId()).isEqualTo(live);
        });
    }

    @Test
    void theFinalRevisionsFilesStayReadableToViewersAfterTheWorkingCopyStopsUsingThem() throws Exception {
        String fileId = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, content_type, is_public, created_at, updated_at) "
                + "VALUES (?,?,'UPLOAD','protein-assets','up/x.png',0.1,'image/png',false,now(),now())", fileId, id("u1"));
        String withImage = SCENE.replace("first version", "see /api/s3/download/" + fileId);
        String withoutImage = SCENE.replace("first version", "no picture now");
        java.util.function.Function<String, Integer> refs = f ->
                jdbc.queryForObject("SELECT count(*) FROM sketch_file_refs WHERE sketch_id = ? AND file_id = ?", Integer.class, id("mine"), f);

        mvc.perform(json(put("/sketch/v1/" + id("mine") + "/scenegraph"), as("u1"), withImage)).andExpect(status().isOk());
        assertThat(refs.apply(fileId)).as("the editor's save records the image").isEqualTo(1);
        JsonNode a = save("With the picture");
        setFinal(as("u1"), q(a.get("id").asText()), 200);

        mvc.perform(json(put("/sketch/v1/" + id("mine") + "/scenegraph"), as("u1"), withoutImage)).andExpect(status().isOk());
        assertThat(refs.apply(fileId)).as("the working copy dropped it, but viewers load the final, which still uses it").isEqualTo(1);

        setFinal(as("u1"), "null", 200);
        assertThat(refs.apply(fileId)).as("no final any more, so nothing keeps it").isZero();
    }

    @Test
    void publishingTakesTheFinalRevisionAndNeedsTheChosenSlideToBeInIt() throws Exception {
        JsonNode a = save("Camera-ready");
        setLive("edited after");
        String liveOnlySlide = SCENE.replace("\"id\":\"s1\"", "\"id\":\"s-live-only\"").replace("first version", "edited after");
        objects.put(livePath, liveOnlySlide.getBytes());
        setFinal(as("u1"), q(a.get("id").asText()), 200);

        MvcResult refused = mvc.perform(json(post("/sketch/v1/publish"), as("u1"),
                "{\"sketchId\":" + q(id("mine")) + ",\"slideId\":\"s-live-only\",\"category\":\"Landscape\",\"description\":\"d\"}"))
                .andExpect(status().isConflict()).andReturn();
        assertThat(body(refused).get("code").asText()).isEqualTo("SLIDE_NOT_IN_FINAL");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM published_sketches WHERE sketch_id = ?", Integer.class, id("mine"))).as("nothing was written").isZero();

        mvc.perform(json(post("/sketch/v1/publish"), as("u1"),
                "{\"sketchId\":" + q(id("mine")) + ",\"slideId\":\"s1\",\"category\":\"Landscape\",\"description\":\"d\"}"))
                .andExpect(status().isCreated());
        String publishedPath = jdbc.queryForObject("SELECT f.path FROM published_sketches p JOIN files f ON f.id = p.sketch_file_id WHERE p.sketch_id = ?", String.class, id("mine"));
        assertThat(new String(objects.get(publishedPath))).as("the published copy is the final revision's slide").contains("first version").doesNotContain("edited after");
    }

    // ---- "always finish by saving a revision" ---------------------------------------------------------------

    @Test
    void theOutlineSaysWhetherTheCurrentContentIsSavedAsARevisionAndRemindsWhenItIsNot() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        JsonNode fresh = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}");
        assertThat(fresh.at("/revisions/currentSavedAs").isNull()).isTrue();
        assertThat(fresh.at("/revisions/latest").isNull()).isTrue();
        assertThat(fresh.at("/revisions/reminder").asText()).contains("create_revision");

        JsonNode saved = newRevisionViaMcp(secret, "Deck v1");
        JsonNode after = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}");
        assertThat(after.at("/revisions/currentSavedAs/name").asText()).isEqualTo("Deck v1");
        assertThat(after.at("/revisions/currentSavedAs/id").asText()).isEqualTo(saved.get("id").asText());
        assertThat(after.at("/revisions/reminder").isMissingNode()).as("nothing to remind about").isTrue();

        setLive("revamped afterwards");
        JsonNode edited = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}");
        assertThat(edited.at("/revisions/currentSavedAs").isNull()).as("changed since the last revision").isTrue();
        assertThat(edited.at("/revisions/latest/name").asText()).isEqualTo("Deck v1");
        assertThat(edited.at("/revisions/reminder").asText()).contains("create_revision");

        newRevisionViaMcp(secret, "Revamp: new look");
        JsonNode done = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("mine")) + "}");
        assertThat(done.at("/revisions/currentSavedAs/name").asText()).isEqualTo("Revamp: new look");
        assertThat(done.at("/revisions/latest/name").asText()).isEqualTo("Revamp: new look");
    }

    @Test
    void thePrivateRevisionStatusIsNotShownToAnEditorWhoSavedNothingOrToAViewer() throws Exception {
        String secret = createToken("[\"sketch:read\",\"sketch:write\"]");
        newRevisionViaMcp(secret, "Owner's own");
        // the viewer's token is the viewer's user: their outline never mentions the owner's revisions
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, file_id, created_at, updated_at) VALUES (?,?,1,?,?,now(),now())",
                id("shared"), "Shared", id("u2"), id("scene"));
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) VALUES (?,?,?, 'VIEW', ?, now())",
                UUID.randomUUID().toString(), id("shared"), id("u1"), id("u2"));
        JsonNode viewed = ok(secret, "get_sketch_outline", "{\"sketchId\":" + q(id("shared")) + "}");
        assertThat(viewed.get("canEdit").asBoolean()).isFalse();
        assertThat(viewed.has("revisions")).isFalse();
    }
}
