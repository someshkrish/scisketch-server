package com.scisketch.render;

import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.repository.FileAssetRepository;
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

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole feature through the real application: HTTP in, security filter, controllers,
 * services, real Postgres (Flyway V1..V12), with only the two outside systems replaced --
 * S3 (an in-memory map) and the platform renderer (returns a small PNG). This is the test that
 * proves the pieces meet: a picked/imported image is saved as the importer's own upload, the
 * poster's scene graph save records it, and people the poster is shared with can then load it
 * while strangers and revoked viewers cannot.
 *
 * Cast: u1 owns an illustration and a graph sketch; u2 (editor of nothing yet) owns a poster; u3 is a
 * stranger. u1 shares the illustration and graph sketch with u2 (VIEW); u2 shares the poster with u3.
 */
@SpringBootTest(properties = "app.db-init-mode=migrate")
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("dev")
class ImportFlowWebTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:17-alpine");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired FileAssetRepository fileAssetRepository;

    @MockBean JwtDecoder jwtDecoder;
    @MockBean S3Service s3Service;
    @MockBean PlatformRenderClient platform;
    @MockBean ThumbnailRenderService thumbnailRenderService;

    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private String run;

    @BeforeEach
    void setUp() throws Exception {
        run = UUID.randomUUID().toString().substring(0, 8);
        // in-memory S3
        doAnswer(inv -> { objects.put(inv.getArgument(1), inv.getArgument(2)); return null; })
                .when(s3Service).uploadBytes(anyString(), anyString(), any(byte[].class), anyString());
        when(s3Service.downloadFile(anyString(), anyString())).thenAnswer(inv -> {
            byte[] b = objects.get(inv.getArgument(1));
            return b == null ? new ByteArrayInputStream(new byte[0]) : new ByteArrayInputStream(b);
        });
        when(jwtDecoder.decode(anyString())).thenAnswer(inv -> {
            String token = inv.getArgument(0);   // the token IS the user id
            return Jwt.withTokenValue(token).header("alg", "none").claim("userId", token).claim("sessionVersion", 1)
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        });
        for (String u : new String[] {"u1", "u2", "u3"}) {
            String id = u + "-" + run;
            jdbc.update("INSERT INTO users (id, email, display_name, created_at, updated_at) VALUES (?,?,?,now(),now())", id, id + "@x.io", "User " + u);
            jdbc.update("INSERT INTO user_session_state (user_id, session_version) VALUES (?, 1)", id);
        }
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(png(120, 80));
        when(platform.renderChart(anyString(), any(), anyInt())).thenReturn(png(60, 40));
    }

    private String u(String n) { return n + "-" + run; }

    private Cookie as(String n) { return new Cookie("jwt_token", u(n)); }

    private static byte[] png(int w, int h) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private void file(String id, String owner, String category, String path, byte[] data) {
        jdbc.update("INSERT INTO files (id, user_id, category, bucket, path, size_mb, content_type, is_public, created_at, updated_at) "
                + "VALUES (?,?,?,'protein-assets',?,0.1,'image/png',false,now(),now())", id, u(owner), category, path);
        if (data != null) objects.put(path, data);
    }

    private void sketch(String id, String name, int type, String owner, String fileId, String thumbId) {
        jdbc.update("INSERT INTO sketches (id, name, type, owner_user_id, file_id, thumbnail_file_id, created_at, updated_at) "
                + "VALUES (?,?,?,?,?,?,now(),now())", id, name, type, u(owner), fileId, thumbId);
    }

    private void share(String sketchId, String toUser, String by) {
        jdbc.update("INSERT INTO sketch_shares (id, sketch_id, shared_with_user_id, permission, shared_by_user_id, created_at) "
                + "VALUES (?,?,?, 'VIEW', ?, now())", UUID.randomUUID().toString(), sketchId, u(toUser), u(by));
    }

    private String id(String base) { return base + "-" + run; }

    /** u1's illustration with two slides, shared with u2. Returns nothing; ids are id("ill"), id("thumb"), id("scene"). */
    private void illustration() {
        String scene = "{\"version\":\"2.0\",\"layers\":[{\"id\":\"s1\",\"title\":\"Intro\",\"nodes\":[]},{\"id\":\"s2\",\"title\":\"Results\",\"nodes\":[]}]}";
        file(id("scene"), "u1", "SKETCH", "scene/" + run + ".json", scene.getBytes());
        file(id("thumb"), "u1", "SKETCH", "thumb/" + run + ".png", new byte[] {7, 7});
        sketch(id("ill"), "Cell signalling", 1, "u1", id("scene"), id("thumb"));
        jdbc.update("INSERT INTO sketch_meta (meta_id, sketch_id, slide_id, slide_name) VALUES (?,?, 's1','Intro'), (?,?, 's2','Results')",
                UUID.randomUUID().toString(), id("ill"), UUID.randomUUID().toString(), id("ill"));
        share(id("ill"), "u2", "u1");
    }

    // ---- pickers over HTTP -------------------------------------------------------------

    @Test
    void unauthenticatedCallersAreRejected() throws Exception {
        mvc.perform(get("/import/v1/illustrations")).andExpect(status().isUnauthorized());
        mvc.perform(post("/import/v1/slide").header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
    }

    @Test
    void sharedIllustrationAndItsSlidesAreListedForTheViewerButNotForAStranger() throws Exception {
        illustration();
        mvc.perform(get("/import/v1/illustrations").cookie(as("u2")).param("scope", "shared").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id("ill")))
                .andExpect(jsonPath("$.content[0].slideCount").value(2))
                .andExpect(jsonPath("$.content[0].permission").value("VIEW"))
                .andExpect(jsonPath("$.size").value(5));

        mvc.perform(get("/import/v1/illustrations/" + id("ill") + "/slides").cookie(as("u2")).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].slideId").value("s1"))
                .andExpect(jsonPath("$.content[0].status").value("PENDING"));

        mvc.perform(get("/import/v1/illustrations").cookie(as("u3")).param("scope", "shared"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get("/import/v1/illustrations/" + id("ill") + "/slides").cookie(as("u3")))
                .andExpect(status().isForbidden());
    }

    @Test
    void theSharedSketchThumbnailLoadsForTheViewerAndIsForbiddenForAStranger() throws Exception {
        illustration();
        mvc.perform(get("/s3/download/" + id("thumb")).cookie(as("u2"))).andExpect(status().isOk());
        mvc.perform(get("/s3/download/" + id("thumb")).cookie(as("u3"))).andExpect(status().isForbidden());
        mvc.perform(get("/s3/download/" + id("thumb")).cookie(as("u1"))).andExpect(status().isOk());
    }

    // ---- import, store, reference, share, revoke ---------------------------------------

    @Test
    void importedSlideBecomesTheImportersUploadAndFollowsThePostersSharing() throws Exception {
        illustration();
        sketch(id("poster"), "My poster", 3, "u2", null, null);

        // u2 (VIEW on the illustration, owner of the poster) imports slide s2; plan FREE caps 600 -> 150 dpi
        String json = "{\"targetSketchId\":\"" + id("poster") + "\",\"sketchId\":\"" + id("ill") + "\",\"slideId\":\"s2\",\"dpi\":600}";
        String response = mvc.perform(post("/import/v1/slide").cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dpi").value(150))
                .andExpect(jsonPath("$.width").value(120))
                .andExpect(jsonPath("$.height").value(80))
                .andReturn().getResponse().getContentAsString();
        verify(platform).renderSlide(any(), eq("s2"), eq(150.0));
        String fileId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(response).get("fileId").asText();

        // an ordinary UPLOAD owned by the importer, not by the illustration's owner
        FileAsset stored = fileAssetRepository.findById(fileId).orElseThrow();
        assertThat(stored.getCategory().name()).isEqualTo("UPLOAD");
        assertThat(stored.getUser().getId()).isEqualTo(u("u2"));
        assertThat(stored.getPath()).contains("Cell signalling - Results (150 dpi).png");

        // u2 can load it; u3 cannot yet
        mvc.perform(get("/s3/download/" + fileId).cookie(as("u2"))).andExpect(status().isOk());
        mvc.perform(get("/s3/download/" + fileId).cookie(as("u3"))).andExpect(status().isForbidden());

        // u2 saves the poster with the image in it -> the reference list records it
        String forged = id("scene"); // a file u2 cannot read (u1's scene-graph file) typed into the scene graph
        String poster = "{\"nodes\":[{\"type\":\"image\",\"properties\":{\"url\":\"/api/s3/download/" + fileId + "\"}},"
                + "{\"type\":\"image\",\"properties\":{\"url\":\"/api/s3/download/" + forged + "\"}}]}";
        mvc.perform(put("/sketch/v1/" + id("poster") + "/scenegraph").cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(poster))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForList("SELECT file_id FROM sketch_file_refs WHERE sketch_id = ?", String.class, id("poster")))
                .containsExactly(fileId);   // the real import is recorded, the forged id is not

        // still invisible to u3 until the poster is shared with them
        mvc.perform(get("/s3/download/" + fileId).cookie(as("u3"))).andExpect(status().isForbidden());
        share(id("poster"), "u3", "u2");
        mvc.perform(get("/s3/download/" + fileId).cookie(as("u3"))).andExpect(status().isOk());
        // the forged id did not become readable through the poster
        mvc.perform(get("/s3/download/" + forged).cookie(as("u3"))).andExpect(status().isForbidden());

        // revoking the share closes access on the very next request
        jdbc.update("UPDATE sketch_shares SET revoked_at = now() WHERE sketch_id = ? AND shared_with_user_id = ?", id("poster"), u("u3"));
        mvc.perform(get("/s3/download/" + fileId).cookie(as("u3"))).andExpect(status().isForbidden());
    }

    @Test
    void importIsRefusedWithoutAccessToTheSourceOrTheTarget() throws Exception {
        illustration();
        sketch(id("poster"), "My poster", 3, "u2", null, null);
        String body = "{\"targetSketchId\":\"" + id("poster") + "\",\"sketchId\":\"" + id("ill") + "\",\"slideId\":\"s1\",\"dpi\":96}";
        // u3 has neither VIEW on the illustration nor EDIT on the poster
        mvc.perform(post("/import/v1/slide").cookie(as("u3")).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        // u2 can view the illustration but cannot import INTO u1's illustration (no EDIT on the target)
        String intoOthers = "{\"targetSketchId\":\"" + id("ill") + "\",\"sketchId\":\"" + id("ill") + "\",\"slideId\":\"s1\",\"dpi\":96}";
        mvc.perform(post("/import/v1/slide").cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(intoOthers)).andExpect(status().isForbidden());
        verify(platform, never()).renderSlide(any(), anyString(), anyDouble());
    }

    @Test
    void importedGraphIsStoredAsAnUploadAndFollowsGraphSketchSharing() throws Exception {
        sketch(id("gsk"), "Assay", 4, "u1", null, null);
        share(id("gsk"), "u2", "u1");
        file(id("ds"), "u1", "DATASET", "ds/" + run + ".json", "{}".getBytes());
        jdbc.update("INSERT INTO datasets (id, name, file_id, project_id, owner_user_id, created_at, updated_at) VALUES (?,?,?,?,?,now(),now())",
                id("d"), "Assay A", id("ds"), id("gsk"), u("u1"));
        jdbc.update("INSERT INTO graphs (id, name, type, dataset_id, created_at, updated_at) VALUES (?,?,?,?,now(),now())",
                id("g"), "Dose response", "bar", id("d"));
        sketch(id("poster"), "My poster", 3, "u2", null, null);

        String body = "{\"targetSketchId\":\"" + id("poster") + "\",\"graphId\":\"" + id("g")
                + "\",\"chartType\":\"bar\",\"body\":{\"data\":[]},\"dpi\":150}";
        mvc.perform(post("/import/v1/graph").cookie(as("u2")).header("X-Requested-With", "XMLHttpRequest")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dose response (150 dpi).png"))
                .andExpect(jsonPath("$.width").value(60));
        verify(platform).renderChart(eq("bar"), any(), eq(150));

        // a stranger cannot import that graph
        mvc.perform(post("/import/v1/graph").cookie(as("u3")).header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON).content(body.replace("\"dpi\":150", "\"dpi\":96"))).andExpect(status().isForbidden());
    }

    @Test
    void theGraphPickerListsSharedGraphsAndTheirImagesLoadForTheViewer() throws Exception {
        sketch(id("gsk"), "Assay", 4, "u1", null, null);
        share(id("gsk"), "u2", "u1");
        file(id("ds"), "u1", "DATASET", "ds/" + run + ".json", "{}".getBytes());
        file(id("gimg"), "u1", "GRAPH", "g/" + run + ".png", png(5, 5));
        jdbc.update("INSERT INTO datasets (id, name, file_id, project_id, owner_user_id, created_at, updated_at) VALUES (?,?,?,?,?,now(),now())",
                id("d"), "Assay A", id("ds"), id("gsk"), u("u1"));
        jdbc.update("INSERT INTO graphs (id, name, type, dataset_id, image_file_id, created_at, updated_at) VALUES (?,?,?,?,?,now(),now())",
                id("g"), "Dose response", "bar", id("d"), id("gimg"));

        mvc.perform(get("/import/v1/graphs").cookie(as("u2")).param("scope", "shared"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(id("g")))
                .andExpect(jsonPath("$.content[0].imageUrl").value("/api/s3/download/" + id("gimg")))
                .andExpect(jsonPath("$.content[0].permission").value("VIEW"));
        mvc.perform(get("/s3/download/" + id("gimg")).cookie(as("u2"))).andExpect(status().isOk());
        mvc.perform(get("/s3/download/" + id("gimg")).cookie(as("u3"))).andExpect(status().isForbidden());
        // the data file behind the graph is readable by the viewer too (the client needs it to rebuild the chart)
        mvc.perform(get("/s3/download/" + id("ds")).cookie(as("u2"))).andExpect(status().isOk());
        mvc.perform(get("/s3/download/" + id("ds")).cookie(as("u3"))).andExpect(status().isForbidden());
    }

    @Test
    void uploadsListIsPagedOverHttpAndOnlyShowsTheCallersFiles() throws Exception {
        for (int i = 0; i < 3; i++) {
            file(id("up" + i), "u2", "UPLOAD", "uploads/" + u("u2") + "/" + UUID.randomUUID() + "_pic" + i + ".png", png(2, 2));
        }
        file(id("other"), "u1", "UPLOAD", "uploads/" + u("u1") + "/" + UUID.randomUUID() + "_secret.png", png(2, 2));
        mvc.perform(get("/s3/uploads").cookie(as("u2")).param("page", "0").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.content.length()").value(2));
        // legacy shape without ?page: a bare array
        mvc.perform(get("/s3/uploads").cookie(as("u2")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3));
    }
}
