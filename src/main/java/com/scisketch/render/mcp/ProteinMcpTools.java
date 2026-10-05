package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.controller.v1.ProteinController;
import com.scisketch.render.mcp.scene.SceneOps;
import com.scisketch.render.mcp.scene.SketchEditor;
import com.scisketch.render.modal.ProteinRecent;
import com.scisketch.render.modal.SourceType;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.ProteinRecentRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.EntitlementService;
import com.scisketch.render.service.FileService;
import com.scisketch.render.service.PdbRcsbClient;
import com.scisketch.render.service.PlatformRenderClient;
import com.scisketch.render.service.SketchFileRefService;
import com.scisketch.render.service.StorageQuotaService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;
import static com.scisketch.render.mcp.McpBounds.cap;
import static com.scisketch.render.mcp.McpBounds.clip;
import static com.scisketch.render.mcp.McpBounds.content;
import static com.scisketch.render.mcp.McpBounds.value;

/**
 * The PDB builder for Claude: find a protein in the RCSB Protein Data Bank, look at it, restyle it, and put it on an illustration, exactly as
 * the editor's PDB panel does. Structures are drawn by Mol* (the same pipeline as the in-app viewer, run headless by the platform service), so
 * a protein looks identical here and in the editor; the style choices are the editor's (11 representations, 9 colour schemes, outline,
 * toon shading, depth cue) plus a camera (rotate, zoom) that stands in for dragging the molecule around.
 *
 * <p>A placed protein is the editor's own object: an image node flagged {@code isPdb} backed by a saved structure in the user's Recents
 * ({@link ProteinRecent}), so the editor's PDB panel lists and re-edits it too. Retrieval talks only to the three configured RCSB hosts
 * ({@link PdbRcsbClient}); there is no URL or file input.</p>
 */
@Component
public class ProteinMcpTools implements McpToolProvider {
    public static final List<String> STRUCTURE_STYLES = List.of("ribbon", "tube", "trace", "lines", "licorice", "ball-stick",
            "vdw", "sas", "ses", "quick-surface", "contact-surface");
    public static final List<String> COLOR_STYLES = List.of("uniform", "sequence", "secondary-str", "hydrophobicity", "temperature",
            "molecule", "chain", "element", "residue");
    public static final List<String> BORDER_STYLES = List.of("none", "thin", "thick");
    public static final List<String> SHADING_STYLES = List.of("flat", "toon");

    private static final String EDITOR_NOTE = "Saved straight to the sketch; if the user has it open in the editor their next autosave can overwrite it, "
            + "so ask them to close or reload it first.";
    private static final Pattern FILE_ID = Pattern.compile("/s3/download/([^/?\"]+)");
    private static final int PLACE_RENDER_PX = 1600;

    private static final ToolArg SKETCH_ID = ToolArg.id("sketchId", "The illustration to put the protein on", true);
    private static final ToolArg REVISION = ToolArg.requiredString("revision",
            "The `revision` from your latest get_sketch_outline / list_nodes / edit result.", 32);
    private static final ToolArg PDB_ID = ToolArg.requiredString("pdbId", "4-character PDB id such as 1CRN or 4HHB (find ids with search_pdb)", 4);

    /** Style and camera arguments carry no schema defaults on purpose: update_protein must tell "not given" from "default". */
    private static final List<ToolArg> STYLE_ARGS = List.of(
            ToolArg.enumOf("structureStyle", "How the protein is drawn (default ribbon). ribbon/tube/trace show the fold; lines/licorice/ball-stick show atoms and bonds; "
                    + "vdw/sas/ses/quick-surface/contact-surface are surfaces", null, STRUCTURE_STYLES.toArray(new String[0])),
            ToolArg.enumOf("colorStyle", "How it is coloured (default sequence = rainbow N to C terminus). secondary-str, hydrophobicity, chain, element, residue, "
                    + "molecule, temperature, or uniform (one colour, set overlayColor)", null, COLOR_STYLES.toArray(new String[0])),
            ToolArg.color("overlayColor", "The single colour for colorStyle=uniform, e.g. #E07A5F"),
            ToolArg.enumOf("borderStyle", "Black outline around the shapes (default none)", null, BORDER_STYLES.toArray(new String[0])),
            ToolArg.enumOf("shadingStyle", "flat (default) or toon (cartoon-like banded shading)", null, SHADING_STYLES.toArray(new String[0])),
            ToolArg.enumOf("depthShadow", "yes adds depth cueing: fog and ambient occlusion so far parts fade (default no)", null, "yes", "no"));
    private static final List<ToolArg> CAMERA_ARGS = List.of(
            ToolArg.number("rotateY", "Turn the molecule left/right about its vertical axis, degrees (-360 to 360)", -360, 360, false),
            ToolArg.number("rotateX", "Tip the molecule forward/back, degrees (-360 to 360)", -360, 360, false),
            ToolArg.number("rotateZ", "Spin the molecule in the picture plane, degrees (-360 to 360)", -360, 360, false),
            ToolArg.number("zoom", "Camera zoom: 1 = the whole molecule in frame, 2 = twice as close (0.2-5)", 0.2, 5, false));

    record Style(String structureStyle, String colorStyle, String overlayColor, String borderStyle, String shadingStyle, boolean depth) {
        static Style defaults() {
            return new Style("ribbon", "sequence", null, "none", "flat", false);
        }

        Map<String, Object> toRenderer() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("structureStyle", structureStyle);
            m.put("colorStyle", colorStyle);
            m.put("overlayColor", "uniform".equals(colorStyle) ? overlayColor : null);
            m.put("borderStyle", borderStyle);
            m.put("shadingStyle", shadingStyle);
            m.put("enableDepthShadow", depth);
            return m;
        }
    }

    record Camera(double rotateX, double rotateY, double rotateZ, double zoom) {
        Map<String, Object> toRenderer() {
            return Map.of("rotateX", rotateX, "rotateY", rotateY, "rotateZ", rotateZ, "zoom", zoom);
        }
    }

    private final ObjectMapper mapper;
    private final PdbRcsbClient rcsb;
    private final PlatformRenderClient platform;
    private final ProteinController proteins;
    private final ProteinRecentRepository recents;
    private final SketchEditor editor;
    private final FileService fileService;
    private final UsersRepository users;
    private final EntitlementService entitlements;
    private final StorageQuotaService quota;
    private final CurrentOrgResolver orgs;
    private final SketchFileRefService refs;

    public ProteinMcpTools(ObjectMapper mapper, PdbRcsbClient rcsb, PlatformRenderClient platform, ProteinController proteins,
            ProteinRecentRepository recents, SketchEditor editor, FileService fileService, UsersRepository users,
            EntitlementService entitlements, StorageQuotaService quota, CurrentOrgResolver orgs, SketchFileRefService refs) {
        this.mapper = mapper;
        this.rcsb = rcsb;
        this.platform = platform;
        this.proteins = proteins;
        this.recents = recents;
        this.editor = editor;
        this.fileService = fileService;
        this.users = users;
        this.entitlements = entitlements;
        this.quota = quota;
        this.orgs = orgs;
        this.refs = refs;
    }

    @Override
    public List<McpTool> tools() {
        List<ToolArg> renderArgs = new ArrayList<>(List.of(PDB_ID));
        renderArgs.addAll(STYLE_ARGS);
        renderArgs.addAll(CAMERA_ARGS);
        renderArgs.add(ToolArg.integer("size", "Picture size in px, square: 256-1600 (default 800)", 256, 1600, 800));
        renderArgs.add(ToolArg.enumOf("background", "white (default) or transparent", "white", "white", "transparent"));

        List<ToolArg> addArgs = new ArrayList<>(List.of(SKETCH_ID, REVISION, ToolArg.id("slideId", "The slide to put it on (default: the first)", false), PDB_ID));
        addArgs.addAll(STYLE_ARGS);
        addArgs.addAll(CAMERA_ARGS);
        addArgs.add(ToolArg.number("x", "Left edge in slide pixels (default 40)", -5000, 5000, false));
        addArgs.add(ToolArg.number("y", "Top edge in slide pixels (default 40)", -5000, 5000, false));
        addArgs.add(ToolArg.number("width", "Width in slide pixels; the height follows the picture (default: fitted to 480)", 20, 5000, false));

        List<ToolArg> updateArgs = new ArrayList<>(List.of(SKETCH_ID, REVISION,
                ToolArg.id("nodeId", "The protein picture on the slide (an object with isPdb true, from list_nodes)", true),
                ToolArg.id("slideId", "Its slide (default: the first)", false)));
        updateArgs.addAll(STYLE_ARGS);
        updateArgs.addAll(CAMERA_ARGS);

        return List.of(
                McpTool.readOnly("search_pdb", "Search the Protein Data Bank",
                        "Find protein structures in the RCSB Protein Data Bank by free text (a protein name, gene, organism, disease, ligand: \"hemoglobin\", "
                                + "\"HIV protease inhibitor\", \"GFP\"). Returns up to 10 entries with id, title, method, resolution, atom count and source organisms, best "
                                + "match first. Use get_pdb_entry for detail and render_protein to look at one. " + NOTE_UNTRUSTED,
                        "library:read",
                        List.of(ToolArg.requiredString("query", "What to search for", 100), ToolArg.integer("rows", "How many results (1-10, default 5)", 1, 10, 5)),
                        (userId, a) -> search(a.str("query"), a.integer("rows"))),

                McpTool.readOnly("get_pdb_entry", "Details of a PDB entry",
                        "Everything worth knowing before drawing a structure: title, experimental method, resolution, release date, size, the molecules in it (name, "
                                + "type, length, source organism, chain letters) and the ligands bound to it. " + NOTE_UNTRUSTED,
                        "library:read", List.of(PDB_ID), (userId, a) -> entry(a.str("pdbId"))),

                McpTool.readOnly("render_protein", "See a protein structure",
                        "Draw a PDB entry with Mol*, the same viewer the editor's PDB panel uses, and return the picture so you can judge style and angle. Choose the "
                                + "representation, colouring, outline, shading and depth cue, and turn or zoom the molecule with rotateX/Y/Z and zoom (relative to the "
                                + "default view). Takes several seconds. Ligands and ions are always shown as ball-and-stick and spheres, as in the editor. When it looks "
                                + "right, put it on an illustration with add_protein. " + NOTE_UNTRUSTED,
                        "library:read", renderArgs, (userId, a) -> render(a)).asHeavy(),

                McpTool.readOnly("list_proteins", "List saved protein structures",
                        "The structures in the user's PDB panel (Recents), newest first, with the style each was saved in and the id of its picture. A structure placed "
                                + "with add_protein appears here too. " + NOTE_UNTRUSTED,
                        "library:read",
                        List.of(ToolArg.integer("page", "0-based page number", 0, 1000, 0), ToolArg.integer("size", "Items per page (max 25)", 1, 25, 10)),
                        (userId, a) -> list(userId, a.integer("page"), a.integer("size"))),

                McpTool.write("add_protein", "Put a protein structure on an illustration",
                        "Retrieve a PDB entry, draw it in the chosen style and angle as a transparent high-resolution picture, save it to the user's PDB panel "
                                + "(Recents) and place it on an illustration slide, exactly like the editor's PDB panel. The picture is a normal image object the user can "
                                + "move and resize; it is flagged as a protein (isPdb, pdbId) so later changes can use update_protein. Without width it is fitted to 480 px. "
                                + "Check the slide with render_slide. " + EDITOR_NOTE,
                        "sketch:write", false, addArgs, (userId, a) -> add(userId, a)).asHeavy(),

                McpTool.write("update_protein", "Restyle a protein already on an illustration",
                        "Change how a placed protein looks: any of the style options and the camera (only the fields you give change; the rest keep the style it was "
                                + "saved with). The structure is drawn again and the picture on the slide is swapped in place, keeping its position and width. The earlier "
                                + "picture stays in the user's PDB panel. " + EDITOR_NOTE,
                        "sketch:write", true, updateArgs, (userId, a) -> update(userId, a)).asHeavy(),

                McpTool.write("delete_protein", "Delete a saved protein structure",
                        "PERMANENTLY delete a structure from the user's PDB panel (its pictures are removed). Refused while the picture is used in any sketch: remove it "
                                + "there first. `confirmName` must be the entry's PDB id exactly. Needs the separate delete permission.",
                        "sketch:delete", true,
                        List.of(ToolArg.id("proteinId", "The saved structure (id from list_proteins)", true),
                                ToolArg.requiredString("confirmName", "The structure's PDB id, exactly, to confirm", 120)),
                        (userId, a) -> delete(userId, a.str("proteinId"), a.str("confirmName"))));
    }

    /** RCSB and id-validation failures carry our own short wording (never upstream text), so the model gets the reason instead of a bare status. */
    private static <T> T rcsbCall(java.util.function.Supplier<T> call) {
        try {
            return call.get();
        } catch (ResponseStatusException e) {
            if (e.getReason() != null && e.getStatusCode().value() != 500) throw new McpToolException(e.getReason());
            throw e;
        }
    }

    private static String pdb(String id) {
        return rcsbCall(() -> PdbRcsbClient.normalise(id));
    }

    // ---- retrieval -----------------------------------------------------------------------------------------------------

    private Object search(String query, int rows) {
        List<String> ids = rcsbCall(() -> rcsb.search(query.trim(), rows));
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode e : rcsbCall(() -> rcsb.entries(ids))) out.add(summary(e, false));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("note", NOTE_UNTRUSTED);
        res.put("results", out);
        res.put("count", out.size());
        return res;
    }

    private Object entry(String pdbId) {
        String id = pdb(pdbId);
        List<JsonNode> found = rcsbCall(() -> rcsb.entries(List.of(id)));
        if (found.isEmpty()) throw new McpToolException("No PDB entry " + id + " was found.");
        Map<String, Object> out = summary(found.get(0), true);
        out.put("note", NOTE_UNTRUSTED);
        return out;
    }

    private static Map<String, Object> summary(JsonNode e, boolean detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("pdbId", e.path("rcsb_id").asText());
        m.put("title", clip(e.path("struct").path("title").asText(""), 200));
        m.put("method", clip(e.path("exptl").path(0).path("method").asText(""), 60));
        JsonNode res = e.path("rcsb_entry_info").path("resolution_combined").path(0);
        m.put("resolutionAngstrom", res.isNumber() ? res.asDouble() : null);
        m.put("atomCount", e.path("rcsb_entry_info").path("deposited_atom_count").isNumber() ? e.path("rcsb_entry_info").path("deposited_atom_count").asInt() : null);
        String released = e.path("rcsb_accession_info").path("initial_release_date").asText("");
        m.put("released", released.length() > 10 ? released.substring(0, 10) : released);
        Set<String> organisms = new LinkedHashSet<>();
        List<Map<String, Object>> polymers = new ArrayList<>();
        for (JsonNode p : e.path("polymer_entities")) {
            for (JsonNode o : p.path("rcsb_entity_source_organism")) organisms.add(clip(o.path("ncbi_scientific_name").asText(""), 80));
            if (polymers.size() < 20) {
                Map<String, Object> pm = new LinkedHashMap<>();
                pm.put("name", clip(p.path("rcsb_polymer_entity").path("pdbx_description").asText(""), 120));
                pm.put("type", clip(p.path("entity_poly").path("rcsb_entity_polymer_type").asText(""), 40));
                pm.put("length", p.path("entity_poly").path("rcsb_sample_sequence_length").isNumber() ? p.path("entity_poly").path("rcsb_sample_sequence_length").asInt() : null);
                List<String> chains = new ArrayList<>();
                p.path("rcsb_polymer_entity_container_identifiers").path("auth_asym_ids").forEach(c -> chains.add(clip(c.asText(), 6)));
                pm.put("chains", cap(chains, 30));
                polymers.add(pm);
            }
        }
        organisms.remove("");
        m.put("organisms", cap(new ArrayList<>(organisms), 5));
        m.put("moleculeCount", e.path("polymer_entities").size());
        if (detail) {
            m.put("molecularWeightKDa", e.path("rcsb_entry_info").path("molecular_weight").isNumber() ? e.path("rcsb_entry_info").path("molecular_weight").asDouble() : null);
            m.put("molecules", polymers);
            List<Map<String, Object>> ligands = new ArrayList<>();
            for (JsonNode n : e.path("nonpolymer_entities")) {
                if (ligands.size() >= 30) break;
                Map<String, Object> lm = new LinkedHashMap<>();
                lm.put("id", clip(n.path("pdbx_entity_nonpoly").path("comp_id").asText(""), 10));
                lm.put("name", clip(n.path("pdbx_entity_nonpoly").path("name").asText(""), 100));
                ligands.add(lm);
            }
            m.put("ligands", ligands);
            int atoms = m.get("atomCount") instanceof Integer i ? i : 0;
            if (atoms > 150_000) m.put("warning", "A very large structure: drawing it may be slow or fail. Prefer a surface-free style (ribbon) and expect a long wait.");
        }
        return m;
    }

    // ---- drawing -------------------------------------------------------------------------------------------------------

    private Object render(ToolArgs a) {
        String id = pdb(a.str("pdbId"));
        Style style = style(a, Style.defaults());
        Camera camera = camera(a, new Camera(0, 0, 0, 1));
        int size = a.integer("size");
        PlatformRenderClient.ProteinImage img = draw(id, style, camera, size, "transparent".equals(a.str("background")));
        return new McpImage(img.png(), "Protein " + id + " (" + style.structureStyle() + ", " + style.colorStyle() + "), " + size + " px. "
                + atoms(img.info()) + " Not saved anywhere: use add_protein to put it on an illustration.");
    }

    private PlatformRenderClient.ProteinImage draw(String id, Style style, Camera camera, int px, boolean transparent) {
        PdbRcsbClient.Structure s = rcsbCall(() -> rcsb.fetchStructure(id));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("format", s.format());
        body.put("data", s.text());
        body.put("label", s.id());
        body.put("style", style.toRenderer());
        body.put("camera", camera.toRenderer());
        body.put("width", px);
        body.put("height", px);
        body.put("transparent", transparent);
        return rcsbCall(() -> platform.renderProtein(body));
    }

    private static String atoms(Map<String, Object> info) {
        return info.get("atomCount") == null ? "" : info.get("atomCount") + " atoms, " + info.get("chainCount") + " chain(s) (" + clip(String.valueOf(info.get("chains")), 40) + ").";
    }

    /** The given fields over a base style; an overlay colour only makes sense with the uniform colour scheme. */
    static Style style(ToolArgs a, Style base) {
        String color = a.has("colorStyle") ? a.str("colorStyle") : base.colorStyle();
        String overlay = a.has("overlayColor") ? a.str("overlayColor") : base.overlayColor();
        if (a.has("overlayColor") && !"uniform".equals(color)) {
            throw new McpToolException("overlayColor is the colour for colorStyle=uniform; set colorStyle to uniform to use it.");
        }
        if ("uniform".equals(color) && overlay == null) overlay = "#4CCFD9";
        return new Style(a.has("structureStyle") ? a.str("structureStyle") : base.structureStyle(), color, overlay,
                a.has("borderStyle") ? a.str("borderStyle") : base.borderStyle(),
                a.has("shadingStyle") ? a.str("shadingStyle") : base.shadingStyle(),
                a.has("depthShadow") ? "yes".equals(a.str("depthShadow")) : base.depth());
    }

    static Camera camera(ToolArgs a, Camera base) {
        return new Camera(a.has("rotateX") ? a.number("rotateX") : base.rotateX(), a.has("rotateY") ? a.number("rotateY") : base.rotateY(),
                a.has("rotateZ") ? a.number("rotateZ") : base.rotateZ(), a.has("zoom") ? a.number("zoom") : base.zoom());
    }

    // ---- saved structures ----------------------------------------------------------------------------------------------

    private Object list(String userId, int page, int size) {
        JsonNode res = McpSupport.body(mapper, proteins.getProteinStructures(userId, page, size, null));
        List<Map<String, Object>> items = new ArrayList<>();
        for (JsonNode p : cap(content(res), size)) items.add(shapeRecent(p));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("proteins", items);
        out.put("page", page);
        out.put("totalElements", value(res, "totalElements"));
        return out;
    }

    private Map<String, Object> shapeRecent(JsonNode p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", value(p, "id"));
        m.put("pdbId", McpBounds.text(p, "pdbId", 40));
        m.put("title", McpBounds.text(p, "title", 200));
        m.put("source", value(p, "sourceType"));
        m.put("status", value(p, "status"));
        m.put("createdAt", value(p, "createdAt"));
        m.put("imageFileId", value(p, "originalImageKey"));
        m.put("style", parseStyleMetadata(p.path("styleMetadata").asText(null)));
        return m;
    }

    private Object parseStyleMetadata(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return McpBounds.bounded(mapper.readTree(json), 600);
        } catch (Exception e) {
            return null;
        }
    }

    private Style styleFromMetadata(String json) {
        Style d = Style.defaults();
        if (json == null || json.isBlank()) return d;
        try {
            JsonNode m = mapper.readTree(json);
            String structure = pick(m, "structureStyle", STRUCTURE_STYLES, d.structureStyle());
            String color = pick(m, "colorStyle", COLOR_STYLES, d.colorStyle());
            String overlay = m.path("overlayColor").isTextual() && m.path("overlayColor").asText().matches("^#[0-9a-fA-F]{6}$") ? m.path("overlayColor").asText() : null;
            return new Style(structure, color, overlay, pick(m, "borderStyle", BORDER_STYLES, d.borderStyle()), pick(m, "shadingStyle", SHADING_STYLES, d.shadingStyle()),
                    m.path("enableDepthShadow").asBoolean(false));
        } catch (Exception e) {
            return d;
        }
    }

    private static String pick(JsonNode m, String key, List<String> allowed, String fallback) {
        String v = m.path(key).asText("");
        return allowed.contains(v) ? v : fallback;
    }

    private Camera cameraFromMetadata(String json) {
        try {
            JsonNode c = mapper.readTree(json == null ? "{}" : json).path("camera");
            return new Camera(c.path("rotateX").asDouble(0), c.path("rotateY").asDouble(0), c.path("rotateZ").asDouble(0), c.path("zoom").asDouble(1));
        } catch (Exception e) {
            return new Camera(0, 0, 0, 1);
        }
    }

    private String styleMetadata(Style s, Camera c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("structureStyle", s.structureStyle());
        m.put("colorStyle", s.colorStyle());
        m.put("borderStyle", s.borderStyle());
        m.put("shadingStyle", s.shadingStyle());
        m.put("enableDepthShadow", s.depth());
        m.put("overlayColor", s.overlayColor());
        m.put("camera", c.toRenderer());   // the editor ignores keys it does not know
        try {
            return mapper.writeValueAsString(m);
        } catch (Exception e) {
            throw new McpToolException("The style could not be saved.");
        }
    }

    /** Draws the structure, checks the storage quota, saves it as the user's own PDB-panel entry and returns it with its (cropped) picture size. */
    private Saved drawAndSave(String userId, String pdbId, Style style, Camera camera) {
        PlatformRenderClient.ProteinImage img = draw(pdbId, style, camera, PLACE_RENDER_PX, true);
        Users user = users.findById(userId).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized"));
        String orgId = orgs.resolve(userId);
        rcsbCall(() -> {
            quota.requireRoom(entitlements.resolve(user, orgId), orgId, img.png().length / (1024.0 * 1024.0));
            return true;
        });

        var saved = proteins.saveRecent(pdbId, new ByteArrayMultipartFile("snapshot.png", "image/png", img.png()), null,
                styleMetadata(style, camera), SourceType.PDB_SEARCH, null, userId);
        JsonNode body = McpSupport.body(mapper, saved);
        String recentId = body.path("id").asText(null);
        String fileId = body.path("originalImageKey").asText(null);
        if (recentId == null || fileId == null) throw new McpToolException("The structure could not be saved.");
        int[] size = readSize(fileId);
        if (size[0] <= 0 || size[1] <= 0) size = new int[] {PLACE_RENDER_PX, PLACE_RENDER_PX};
        return new Saved(recentId, fileId, size[0], size[1], body.path("status").asText(""), img.info());
    }

    private record Saved(String recentId, String fileId, int width, int height, String status, Map<String, Object> info) {
    }

    // ---- placing and editing -----------------------------------------------------------------------------------------

    private Object add(String userId, ToolArgs a) {
        String sketchId = a.str("sketchId");
        SketchEditor.Snapshot pre = editor.requireEditable(userId, sketchId, a.str("revision"));
        if (pre.poster()) throw new McpToolException("Proteins are placed on illustrations (draw it there, then import the slide onto a poster with add_poster_image).");
        String id = pdb(a.str("pdbId"));
        Style style = style(a, Style.defaults());
        Camera camera = camera(a, new Camera(0, 0, 0, 1));
        Saved saved = drawAndSave(userId, id, style, camera);
        String url = "/api/s3/download/" + saved.fileId();

        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("revision"), (doc, poster) -> {
            if (poster) throw new McpToolException("Proteins are placed on illustrations.");
            SceneOps.bootstrapIllustration(doc);
            ObjectNode graph = SceneOps.graphFor(doc, false, a.str("slideId"));
            String nodeId = SceneOps.addImage(graph, url, saved.width(), saved.height(), a.has("width") ? a.number("width") : null, null,
                    a.has("x") ? a.number("x") : 40, a.has("y") ? a.number("y") : 40);
            ObjectNode props = (ObjectNode) graph.path("nodes").path(nodeId).path("properties");
            props.put("isPdb", true);
            props.put("pdbId", id);
            props.put("proteinId", saved.recentId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", nodeId);
            m.put("slideId", a.has("slideId") ? a.str("slideId") : doc.path("layers").path(0).path("id").asText());
            m.put("width", props.path("width").asDouble());
            m.put("height", props.path("height").asDouble());
            return m;
        });
        return result(r, id, saved, style);
    }

    private Object update(String userId, ToolArgs a) {
        String sketchId = a.str("sketchId");
        SketchEditor.Snapshot pre = editor.requireEditable(userId, sketchId, a.str("revision"));
        if (pre.poster()) throw new McpToolException("This is a poster; proteins live on illustration slides.");
        JsonNode node = findNode(pre.doc(), a.str("nodeId"), a.str("slideId"));
        if (node == null) throw new McpToolException("Node not found on that slide. Use list_nodes for ids.");
        JsonNode props = node.path("properties");
        if (!props.path("isPdb").asBoolean(false)) throw new McpToolException("That object is not a protein picture (isPdb is not set). Use add_protein to place one.");
        String pdbId = pdb(props.path("pdbId").asText(""));

        // the style it was saved with is the baseline, so "only change the colour" keeps everything else
        String fileId = fileIdOf(props.path("url").asText(""));
        ProteinRecent previous = fileId == null ? null : recents.findFirstByOriginalImageFile_IdAndUser_Id(fileId, userId).orElse(null);
        String metadata = previous == null ? null : previous.getStyleMetadata();
        Style style = style(a, styleFromMetadata(metadata));
        Camera camera = camera(a, cameraFromMetadata(metadata));
        Saved saved = drawAndSave(userId, pdbId, style, camera);
        String url = "/api/s3/download/" + saved.fileId();

        SketchEditor.EditResult r = editor.edit(userId, sketchId, a.str("revision"), (doc, poster) -> {
            JsonNode live = findNode(doc, a.str("nodeId"), a.str("slideId"));
            if (!(live instanceof ObjectNode n)) throw new McpToolException("That object is no longer on the slide.");
            ObjectNode p = n.withObject("properties");
            double w = p.path("width").asDouble(saved.width());
            p.put("url", url);
            p.put("proteinId", saved.recentId());
            p.put("height", w * saved.height() / saved.width());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", a.str("nodeId"));
            m.put("width", w);
            m.put("height", p.path("height").asDouble());
            return m;
        });
        return result(r, pdbId, saved, style);
    }

    private Object result(SketchEditor.EditResult r, String pdbId, Saved saved, Style style) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("revision", r.revision());
        @SuppressWarnings("unchecked") Map<String, Object> placed = (Map<String, Object>) r.result();
        out.putAll(placed);
        out.put("pdbId", pdbId);
        out.put("proteinId", saved.recentId());
        out.put("imageFileId", saved.fileId());
        out.put("style", style.toRenderer());
        out.put("processing", saved.status());
        out.put("structure", saved.info());
        out.put("saved", true);
        return out;
    }

    /** A node by id on the given slide (default: the first), searched in the slide's scene graph. */
    private static JsonNode findNode(JsonNode doc, String nodeId, String slideId) {
        JsonNode layers = doc.path("layers");
        if (!layers.isArray()) return null;
        for (JsonNode layer : layers) {
            if (slideId != null ? !slideId.equals(layer.path("id").asText()) : layer != layers.get(0)) continue;
            return layer.path("sceneGraph").path("nodes").get(nodeId);
        }
        return null;
    }

    private static String fileIdOf(String url) {
        Matcher m = FILE_ID.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private Object delete(String userId, String proteinId, String confirmName) {
        ProteinRecent p = recents.findById(proteinId).filter(x -> x.getUser() != null && x.getUser().getId().equals(userId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Protein not found"));
        if (!p.getPdbId().equalsIgnoreCase(confirmName.trim())) {
            throw new McpToolException("confirmName must be this structure's PDB id (" + clip(p.getPdbId(), 40) + "). Nothing was deleted.");
        }
        long uses = p.getOriginalImageKey() == null ? 0 : refs.usageCount(p.getOriginalImageKey());
        if (uses > 0) {
            throw new McpToolException("This structure's picture is used in " + uses + " sketch(es). Remove it there first (remove_nodes), otherwise those sketches would lose the image.");
        }
        McpSupport.body(mapper, proteins.deleteRecent(proteinId, userId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deleted", true);
        out.put("pdbId", p.getPdbId());
        return out;
    }

    /** Width and height from the image header; {0,0} if unreadable. */
    private int[] readSize(String fileId) {
        try (InputStream in = fileService.download(fileId); ImageInputStream iis = ImageIO.createImageInputStream(in)) {
            if (iis == null) return new int[] {0, 0};
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) return new int[] {0, 0};
            ImageReader reader = readers.next();
            try {
                reader.setInput(iis);
                return new int[] {reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return new int[] {0, 0};
        }
    }
}
