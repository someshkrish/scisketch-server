package com.scisketch.render;

import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.*;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class RenderApplicationTests {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired
    private UsersRepository usersRepository;

    @Autowired
    private SketchRepository sketchRepository;

    @Autowired
    private DatasetRepository datasetRepository;

    @Autowired
    private GraphRepository graphRepository;

    @Autowired
    private GraphConfigRepository graphConfigRepository;

    @Autowired
    private FileAssetRepository fileAssetRepository;

    @Autowired
    private UserSessionStateRepository userSessionStateRepository;

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    @Test
    void testEndpoints() throws Exception {
        // Create test user + its session state in ONE transaction -- outside a
        // transaction (the default for a bare repository call), `user` goes
        // detached the moment usersRepository.save(user) returns, and handing a
        // detached parent to a @MapsId child's save() confuses Hibernate into
        // re-inserting the parent too. Real callers (AuthService) never hit this
        // since their whole flow is already one @Transactional method; this is
        // purely a test-setup artifact of the two saves being independent calls.
        Users user = new Users();
        user.setId("test-user-id-" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail("test-" + UUID.randomUUID().toString().substring(0, 8) + "@scisketch.com");
        user.setDisplayName("Test User");
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // Use the returned (managed) instance, not the one passed in -- `user`
            // already has a manually-assigned, non-null id at this point, so
            // Spring Data's save() takes the merge() path (not persist()), which
            // returns a different managed copy and leaves `user` itself detached.
            // Handing that stale reference to the @MapsId child below is exactly
            // what caused the "different object, same identifier" session conflict.
            Users managedUser = usersRepository.save(user);
            UserSessionState sessionState = new UserSessionState();
            sessionState.setUser(managedUser);
            sessionState.setSessionVersion(1);
            userSessionStateRepository.save(sessionState);
        });

        // Mock JWT token decoding
        Jwt jwt = Jwt.withTokenValue("mock-token")
                .header("alg", "none")
                .claim("userId", user.getId())
                .claim("sessionVersion", 1)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        when(jwtDecoder.decode(anyString())).thenReturn(jwt);

        Cookie cookie = new Cookie("jwt_token", "mock-token");

        // 1. Test GET /sketch/v1/list
        mockMvc.perform(get("/sketch/v1/list")
                .cookie(cookie)
                .param("page", "0")
                .param("size", "5")
                .param("sortBy", "updatedAt")
                .param("sortDir", "desc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.number").value(0))
                .andExpect(jsonPath("$.size").value(5));

        // Create a sketch and dataset to test graphs
        Sketch sketch = new Sketch();
        sketch.setOwner(user);
        sketch.setName("Test Project");
        sketch.setType(4); // Graph
        sketch = sketchRepository.save(sketch);

        FileAsset datasetFile = new FileAsset();
        datasetFile.setBucket("protein-assets");
        datasetFile.setPath("datasets/test.json");
        datasetFile.setSizeMb(0.01);
        datasetFile.setContentType("application/json");
        datasetFile.setCategory(FileCategory.DATASET);
        datasetFile.setUser(user);
        datasetFile = fileAssetRepository.save(datasetFile);

        Dataset dataset = new Dataset();
        dataset.setOwner(user);
        dataset.setName("Test Sheet");
        dataset.setProjectId(sketch.getId());
        dataset.setFile(datasetFile);
        dataset = datasetRepository.save(dataset);

        // 2. Test GET /graphs
        mockMvc.perform(get("/graphs")
                .cookie(cookie)
                .param("projectId", sketch.getId())
                .param("page", "0")
                .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray());

        // Create a graph to test edit context
        Graph graph = new Graph();
        graph.setDataset(dataset);
        graph.setName("Test Graph");
        graph.setType("box");
        graph = graphRepository.save(graph);

        // 3. Test GET /graphs/{id}/edit-context (which will auto-initialize config and subdataset)
        mockMvc.perform(get("/graphs/" + graph.getId() + "/edit-context")
                .cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graph.id").value(graph.getId()))
                .andExpect(jsonPath("$.config.x_axis").isEmpty())
                .andExpect(jsonPath("$.sub_dataset.id").isNotEmpty());

        // 4. Test PUT /graphs/{id} to save style overrides
        String updatePayload = """
                {
                  "name": "Updated Graph Name",
                  "styleOverrides": {
                    "title": "My Chart Title",
                    "xLabel": "Custom X Axis",
                    "yLabel": "Custom Y Axis",
                    "titleFontSize": 18,
                    "titleFontWeight": "bold",
                    "axisFontSize": 14,
                    "axisFontWeight": "normal",
                    "tickFontSize": 12,
                    "selectedPalette": "customPalette",
                    "bgColor": "#ffffff",
                    "gridColor": "#aaaaaa",
                    "showGrid": true,
                    "colors": ["#111111", "#222222"],
                    "legendPosition": "right",
                    "textColor": "#000000",
                    "fontFamily": "Arial",
                    "fontStyle": "italic"
                  }
                }
                """;

        mockMvc.perform(put("/graphs/" + graph.getId())
                .cookie(cookie)
                .header("X-Requested-With", "XMLHttpRequest")
                .contentType(MediaType.APPLICATION_JSON)
                .content(updatePayload))
                .andExpect(status().isOk());

        // 5. Test GET /graphs/{id}/edit-context to ensure style overrides are served from the new table
        mockMvc.perform(get("/graphs/" + graph.getId() + "/edit-context")
                .cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.graph.name").value("Updated Graph Name"))
                .andExpect(jsonPath("$.config.style_overrides.title").value("My Chart Title"))
                .andExpect(jsonPath("$.config.style_overrides.xLabel").value("Custom X Axis"))
                .andExpect(jsonPath("$.config.style_overrides.titleFontSize").value(18))
                .andExpect(jsonPath("$.config.style_overrides.showGrid").value(true))
                .andExpect(jsonPath("$.config.style_overrides.colors[0]").value("#111111"));
    }
}
