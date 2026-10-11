package com.scisketch.render.service;

import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.FileAsset;
import com.scisketch.render.modal.FileCategory;
import com.scisketch.render.modal.Graph;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.SketchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for ImageImportService: the order of checks (rate limit, dpi, access, quota, render),
 * what is sent to the platform, and what is stored. Collaborators are mocked; the platform call is
 * covered separately (PlatformRenderClientTest) and the real DB queries by ImportPickerIntegrationTest.
 */
class ImageImportServiceTest {

    private AccessControlService access;
    private SketchRepository sketchRepository;
    private GraphRepository graphRepository;
    private FileService fileService;
    private SceneGraphImageInliner inliner;
    private PlatformRenderClient platform;
    private EntitlementService entitlementService;
    private CurrentOrgResolver orgResolver;
    private StorageQuotaService quota;
    private ImportRateLimiter limiter;
    private ImageImportService service;
    private Users user;

    @BeforeEach
    void setUp() {
        access = mock(AccessControlService.class);
        sketchRepository = mock(SketchRepository.class);
        graphRepository = mock(GraphRepository.class);
        fileService = mock(FileService.class);
        inliner = mock(SceneGraphImageInliner.class);
        platform = mock(PlatformRenderClient.class);
        entitlementService = mock(EntitlementService.class);
        orgResolver = mock(CurrentOrgResolver.class);
        quota = mock(StorageQuotaService.class);
        limiter = mock(ImportRateLimiter.class);
        service = new ImageImportService(access, sketchRepository, graphRepository, fileService, SketchContentTestSupport.plain(), inliner, platform,
                entitlementService, orgResolver, quota, limiter, "bucket");

        user = new Users();
        user.setId("u1");
        when(orgResolver.resolve("u1")).thenReturn("org1");
        when(entitlementService.resolve(any(), eq("org1"))).thenReturn(new Entitlement("PRO", "Pro", 300, false, Set.of()));
        when(fileService.upload(anyString(), anyString(), any(byte[].class), anyString(), any(), any())).thenAnswer(inv -> {
            FileAsset f = new FileAsset();
            f.setId("new-file");
            return f;
        });
    }

    private static byte[] png(int w, int h) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private Sketch illustration() {
        Sketch s = new Sketch();
        s.setId("ill1");
        s.setName("Cell signalling");
        s.setType(1);
        FileAsset f = new FileAsset();
        f.setId("scene-file");
        s.setFile(f);
        return s;
    }

    private void sceneGraph(String json) throws Exception {
        when(fileService.download("scene-file")).thenReturn(new ByteArrayInputStream(json.getBytes()));
    }

    private static final String SCENE = "{\"version\":\"2.0\",\"layers\":["
            + "{\"id\":\"s1\",\"title\":\"Intro\",\"nodes\":[]},{\"id\":\"s2\",\"title\":\"Results\",\"nodes\":[]}]}";

    // ---- slide -------------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    void slideImportRendersOnlyTheRequestedSlideAtTheClampedDpiAndStoresAnUpload() throws Exception {
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph(SCENE);
        when(platform.renderSlide(any(), eq("s2"), anyDouble())).thenReturn(png(300, 200));

        ImageImportService.ImportedImage result = service.importSlide(user, "poster1", "ill1", "s2", 600, null, null);

        // requested 600, plan allows 300
        ArgumentCaptor<Map<String, Object>> sent = ArgumentCaptor.forClass(Map.class);
        verify(platform).renderSlide(sent.capture(), eq("s2"), eq(300.0));
        List<Map<String, Object>> layers = (List<Map<String, Object>>) sent.getValue().get("layers");
        assertEquals(1, layers.size());
        assertEquals("s2", layers.get(0).get("id"));
        assertEquals("2.0", sent.getValue().get("version")); // other scene-level fields are kept

        // inlined as the importing user, from the one-slide copy
        verify(inliner).inline(sent.getValue(), "u1");

        // stored as a user-owned upload
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(fileService).upload(eq("bucket"), key.capture(), any(byte[].class), eq("image/png"), eq(user), eq(FileCategory.UPLOAD));
        assertTrue(key.getValue().startsWith("uploads/u1/"));
        assertTrue(key.getValue().endsWith("Cell signalling - Results (300 dpi).png"));

        assertEquals("new-file", result.fileId());
        assertEquals("/api/s3/download/new-file", result.url());
        assertEquals(300, result.width());
        assertEquals(200, result.height());
        assertEquals(300, result.dpi());
        assertEquals(300, result.requestedDpi());
        assertEquals(false, result.capped());
    }

    @Test
    @SuppressWarnings("unchecked")
    void withAFrameTheDpiIsTheResolutionInsideThatFrame() throws Exception {
        // a 960 x 672 slide in an 8 x 6 in frame at 300 dpi: the slide is 'contain'-fitted by width (8 in),
        // so it must be 2400 px wide = 2.5x native = platform dpi 240.
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph(SCENE);
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(png(2400, 1680));

        ImageImportService.ImportedImage r = service.importSlide(user, "poster1", "ill1", "s1", 300, 8.0, 6.0);

        verify(platform).renderSlide(any(), eq("s1"), eq(240.0));
        assertEquals(300, r.dpi());
        assertEquals(false, r.capped());
    }

    @Test
    void accessIsCheckedOnTargetForEditAndOnSourceForView() throws Exception {
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph(SCENE);
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(png(10, 10));
        service.importSlide(user, "poster1", "ill1", "s1", 96, null, null);
        verify(access).requireAccess(ResourceType.SKETCH, "poster1", "u1", AccessLevel.EDIT);
        verify(access).requireAccess(ResourceType.SKETCH, "ill1", "u1", AccessLevel.VIEW);
    }

    @Test
    void noAccessToTheSourceStopsBeforeAnyRenderOrStorage() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"))
                .when(access).requireAccess(ResourceType.SKETCH, "ill1", "u1", AccessLevel.VIEW);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(platform, never()).renderSlide(any(), any(), anyDouble());
        verify(fileService, never()).upload(any(), any(), any(byte[].class), any(), any(), any());
    }

    @Test
    void noEditAccessToTheTargetStopsBeforeAnyRender() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"))
                .when(access).requireAccess(ResourceType.SKETCH, "poster1", "u1", AccessLevel.EDIT);
        assertThrows(ResponseStatusException.class, () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
        verify(platform, never()).renderSlide(any(), any(), anyDouble());
    }

    @Test
    void unknownSlideIs404() throws Exception {
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph(SCENE);
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "nope", 300, null, null));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(platform, never()).renderSlide(any(), any(), anyDouble());
    }

    @Test
    void aPosterOrGraphSketchIsNotAnIllustrationSource() {
        for (int type : new int[] {3, 4}) {
            Sketch s = illustration();
            s.setType(type);
            when(sketchRepository.findById("ill1")).thenReturn(Optional.of(s));
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        }
    }

    @Test
    void anIllustrationWithNoSavedContentIs404() {
        Sketch s = illustration();
        s.setFile(null);
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(s));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void dpiBelowTheMinimumIsABadRequestAndNothingElseRuns() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "s1", 10, null, null));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verify(access, never()).requireAccess(any(), any(), any(), any());
    }

    @Test
    void aFullWorkspaceIsRefusedBeforeRendering() throws Exception {
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph(SCENE);
        doThrow(new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "STORAGE_QUOTA_EXCEEDED"))
                .when(quota).requireRoom(any(), eq("org1"), anyDouble());
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, ex.getStatusCode());
        verify(platform, never()).renderSlide(any(), any(), anyDouble());
    }

    @Test
    void theRateLimiterRunsFirst() {
        doThrow(new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "slow down")).when(limiter).check("u1");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.importSlide(user, "poster1", "ill1", "s1", 300, null, null));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());
        verify(access, never()).requireAccess(any(), any(), any(), any());
    }

    // ---- render planning ---------------------------------------------------------------

    @Test
    void withoutAFrameDpiIsRelativeToTheSlidesNativeSize() {
        ImageImportService.SlidePlan p = ImageImportService.planSlide(960, 672, 96, null, null);
        assertEquals(96.0, p.platformDpi(), 1e-9);
        assertEquals(960, p.width());
        assertEquals(672, p.height());
        assertEquals(96, p.effectiveDpi());
        ImageImportService.SlidePlan p300 = ImageImportService.planSlide(960, 672, 300, null, null);
        assertEquals(300.0, p300.platformDpi(), 1e-9);
        assertEquals(3000, p300.width());
        assertEquals(2100, p300.height());
        assertEquals(300, p300.effectiveDpi());
    }

    @Test
    void aFrameFitsTheSlideByTheLimitingDimension() {
        // 960x672 slide, frame 8 x 3 in at 300 dpi: height limits (3 in -> 900 px), so width = 900*960/672
        ImageImportService.SlidePlan p = ImageImportService.planSlide(960, 672, 300, 8.0, 3.0);
        assertEquals(1286, p.width());
        assertEquals(900, p.height());
        // placed width is 3 * 960/672 = 4.2857 in -> 1286 / 4.2857 = 300 dpi
        assertEquals(300, p.effectiveDpi());
        assertEquals(false, p.capped());
    }

    @Test
    void aSmallFrameNeedsFewerPixelsThanTheNativeSlide() {
        // 2 in frame at 150 dpi = 300 px wide: well below native 960, so scale < 1 (platform dpi 30)
        ImageImportService.SlidePlan p = ImageImportService.planSlide(960, 672, 150, 2.0, 2.0);
        assertEquals(300, p.width());
        assertEquals(30.0, p.platformDpi(), 0.01);
    }

    @Test
    void aHugeFrameIsCappedAndReportsTheDpiItReached() {
        // 40 in frame at 600 dpi would be 24,000 px; capped by the platform maximum (6.25x) first
        ImageImportService.SlidePlan p = ImageImportService.planSlide(960, 672, 600, 40.0, 30.0);
        assertEquals(true, p.capped());
        assertEquals(600.0, p.platformDpi(), 1e-9);
        assertEquals(6000, p.width());
        assertTrue(p.effectiveDpi() < 600);   // 6000 px over ~40 in = 150 dpi
    }

    @Test
    void aVeryLargeSlideIsCappedByTheSideAndPixelLimits() {
        // 8000 x 6000 slide at native size is 48 MP (ok); at 300 dpi (3.125x) would be 468 MP -> capped by pixels
        ImageImportService.SlidePlan p = ImageImportService.planSlide(8000, 6000, 300, null, null);
        assertEquals(true, p.capped());
        assertTrue(p.width() <= 12_000 && p.height() <= 12_000);
        assertTrue(p.width() * p.height() <= 100_000_000L + 100_000);
    }

    @Test
    void theStorageEstimateFollowsThePixelCount() {
        // 960 x 672 native = 0.645 MP -> about 0.32 MB; 3000 x 2100 = 6.3 MP -> about 3.2 MB (0.5 MB per megapixel)
        assertEquals(0.32, ImageImportService.planSlide(960, 672, 96, null, null).estimatedMb(), 0.01);
        assertEquals(3.15, ImageImportService.planSlide(960, 672, 300, null, null).estimatedMb(), 0.05);
        assertTrue(ImageImportService.planSlide(960, 672, 24, null, null).estimatedMb() >= 0.2); // floor
    }

    @Test
    void slideDimensionsComeFromTheSavedSlideOrFallBackToTheDefaults() throws Exception {
        when(sketchRepository.findById("ill1")).thenReturn(Optional.of(illustration()));
        sceneGraph("{\"layers\":[{\"id\":\"big\",\"width\":1920,\"height\":1080,\"title\":\"Wide\"}]}");
        when(platform.renderSlide(any(), anyString(), anyDouble())).thenReturn(png(10, 10));
        service.importSlide(user, "poster1", "ill1", "big", 96, 20.0, 11.25);   // frame exactly matches 1920x1080 at 96 dpi/in*2
        // 20 in x 96 dpi = 1920 px = native -> platform dpi 96
        verify(platform).renderSlide(any(), eq("big"), eq(96.0));
    }

    @Test
    void theChartEstimateGrowsWithTheSquareOfTheDpiAndHasAFloor() {
        // 9 x 5.5 in at 300 dpi = 2700 x 1650 = 4.455 MP -> 0.45 MB at 0.1 MB per megapixel
        assertEquals(0.4455, ImageImportService.estimateChartMb(300), 0.001);
        assertEquals(4 * ImageImportService.estimateChartMb(150), ImageImportService.estimateChartMb(300), 0.001);
        assertEquals(0.1, ImageImportService.estimateChartMb(24), 1e-9); // floor
    }

    // ---- graph -------------------------------------------------------------------------

    private Graph graph(String projectId) {
        Dataset d = new Dataset();
        d.setId("d1");
        d.setProjectId(projectId);
        Graph g = new Graph();
        g.setId("g1");
        g.setName("Dose response");
        g.setDataset(d);
        return g;
    }

    @Test
    void graphImportChecksViewOnTheGraphsSketchRendersTheClientsBodyAndStoresAnUpload() throws Exception {
        when(graphRepository.findById("g1")).thenReturn(Optional.of(graph("gsk1")));
        Map<String, Object> body = Map.of("data", List.of());
        when(platform.renderChart(eq("bar"), eq(body), anyInt())).thenReturn(png(40, 30));

        ImageImportService.ImportedImage r = service.importGraph(user, "poster1", "g1", "bar", body, 150);

        verify(access).requireAccess(ResourceType.SKETCH, "poster1", "u1", AccessLevel.EDIT);
        verify(access).requireAccess(ResourceType.SKETCH, "gsk1", "u1", AccessLevel.VIEW);
        verify(platform).renderChart("bar", body, 150);
        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(fileService).upload(eq("bucket"), key.capture(), any(byte[].class), eq("image/png"), eq(user), eq(FileCategory.UPLOAD));
        assertTrue(key.getValue().endsWith("Dose response (150 dpi).png"));
        assertEquals(40, r.width());
        assertEquals(30, r.height());
    }

    @Test
    void graphDpiIsClampedToThePlan() throws Exception {
        when(graphRepository.findById("g1")).thenReturn(Optional.of(graph("gsk1")));
        when(platform.renderChart(any(), any(), anyInt())).thenReturn(png(2, 2));
        service.importGraph(user, "poster1", "g1", "bar", Map.of(), 600);
        verify(platform).renderChart(eq("bar"), any(), eq(300));
    }

    @Test
    void noViewAccessToTheGraphsSketchStopsBeforeRender() {
        when(graphRepository.findById("g1")).thenReturn(Optional.of(graph("gsk1")));
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied"))
                .when(access).requireAccess(ResourceType.SKETCH, "gsk1", "u1", AccessLevel.VIEW);
        assertThrows(ResponseStatusException.class, () -> service.importGraph(user, "poster1", "g1", "bar", Map.of(), 150));
        verify(platform, never()).renderChart(any(), any(), anyInt());
    }

    @Test
    void graphWithoutAProjectOrUnknownGraphIs404() {
        when(graphRepository.findById("g1")).thenReturn(Optional.of(graph(null)));
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.importGraph(user, "poster1", "g1", "bar", Map.of(), 150)).getStatusCode());
        when(graphRepository.findById("zz")).thenReturn(Optional.empty());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ResponseStatusException.class,
                () -> service.importGraph(user, "poster1", "zz", "bar", Map.of(), 150)).getStatusCode());
    }

    @Test
    void graphImportRequiresAChartTypeAndBody() {
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.importGraph(user, "poster1", "g1", " ", Map.of(), 150)).getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.importGraph(user, "poster1", "g1", "bar", null, 150)).getStatusCode());
    }

    // ---- helpers -----------------------------------------------------------------------

    @Test
    void fileNamesAreSanitisedAndBounded() {
        assertEquals("a_b_c", ImageImportService.safeFileName("a/b\\c").replace("__", "_"));
        assertEquals("image", ImageImportService.safeFileName("   "));
        assertEquals("image", ImageImportService.safeFileName(null));
        assertEquals(120, ImageImportService.safeFileName("x".repeat(500)).length());
        assertTrue(!ImageImportService.safeFileName("../../etc/passwd").contains("/"));
    }

    @Test
    void pngSizeReadsTheHeaderAndToleratesGarbage() throws Exception {
        assertEquals(7, ImageImportService.pngSize(png(7, 3))[0]);
        assertEquals(3, ImageImportService.pngSize(png(7, 3))[1]);
        assertEquals(0, ImageImportService.pngSize(new byte[] {1, 2, 3})[0]);
    }
}
