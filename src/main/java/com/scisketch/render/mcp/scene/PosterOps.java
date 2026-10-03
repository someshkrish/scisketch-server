package com.scisketch.render.mcp.scene;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.scisketch.render.mcp.McpToolException;
import com.scisketch.render.mcp.ToolArg;
import com.scisketch.render.mcp.ToolArgs;
import com.scisketch.render.modal.poster.InsertSectionResponse;
import com.scisketch.render.modal.poster.LayoutNode;
import com.scisketch.render.modal.poster.SectionInsertion;
import com.scisketch.render.service.PosterLayoutService;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Adds and removes poster sections and the text blocks inside them -- a port of what the poster editor does
 * ({@code posterReducer.js}: {@code createSectionSceneGraph}, {@code insertContent}, {@code DELETE_NODE}), with every
 * layout decision delegated to the SAME {@link PosterLayoutService} the editor calls, so a section placed here lands
 * exactly where the editor would put it.
 *
 * <p>Saved poster format: {@code { sceneGraph:{root,nodes}, layoutState:{id:{row,col,rowSpan,colSpan}}, numCols, numRows,
 * settings, ... }}. A section is a {@code group} node (subType {@code section} or {@code title}) holding a {@code header}
 * text node and its content blocks; sections are positioned only by {@code layoutState} (their transform stays 0,0), and a
 * section's content blocks are positioned by the section's own {@code properties.contentLayoutState}.</p>
 */
@Component
public class PosterOps {
    public static final int MAX_SECTIONS = 30;
    public static final int MAX_CONTENT_PER_SECTION = 20;

    private static final JsonNodeFactory F = JsonNodeFactory.instance;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Same table as POSTER_THEMES in posterReducer.js: name -> [banner, header, contrast]. */
    private static final Map<String, String[]> THEMES = Map.ofEntries(
            Map.entry("Berry Purple", new String[] {"#5C1040", "#8B2060", "#FFFFFF"}),
            Map.entry("Bright Blue", new String[] {"#0070CC", "#0070CC", "#FFFFFF"}),
            Map.entry("Bright Red", new String[] {"#B52020", "#C42828", "#FFFFFF"}),
            Map.entry("Bright Teal", new String[] {"#005F5F", "#006B6B", "#FFFFFF"}),
            Map.entry("Classic Blue", new String[] {"#1A3A8F", "#2B5CE6", "#FFFFFF"}),
            Map.entry("Classic Magenta", new String[] {"#8B2060", "#B03080", "#FFFFFF"}),
            Map.entry("Classic Purple", new String[] {"#3D1A8F", "#5E30C8", "#FFFFFF"}),
            Map.entry("Classic Red", new String[] {"#7A1010", "#A81A1A", "#FFFFFF"}),
            Map.entry("Classic Teal", new String[] {"#0A4A4A", "#0D6B6B", "#FFFFFF"}),
            Map.entry("Forest Green", new String[] {"#0F3320", "#1A5C35", "#FFFFFF"}),
            Map.entry("Navy Blue", new String[] {"#0D1F4E", "#1A4CC8", "#FFFFFF"}),
            Map.entry("Sunset Orange", new String[] {"#8F3010", "#9E5B00", "#FFFFFF"}));
    private static final String DEFAULT_THEME = "Forest Green";

    // 48 x 36 in at 96 dpi, 0.75in gap / header, 0.25in content margin (posterConstants.js)
    private static final int DEFAULT_WIDTH = 48 * 96;
    private static final int DEFAULT_HEIGHT = 36 * 96;

    private final PosterLayoutService layout;
    private final ObjectMapper mapper;

    public PosterOps(PosterLayoutService layout, ObjectMapper mapper) {
        this.layout = layout;
        this.mapper = mapper;
    }

    // ---- bootstrap -------------------------------------------------------------------------------------

    /**
     * A poster created through the API has only a stub document (name, size, colour). The editor builds the real state
     * on first open; this does the same so sections can be added to a brand-new poster. A poster that already has a
     * scene graph only gets any missing layout defaults filled in ({@code ensurePosterLayoutDefaults}).
     */
    public void bootstrap(ObjectNode doc) {
        dropStrayLayers(doc);
        JsonNode sg = doc.get("sceneGraph");
        boolean hasGraph = sg != null && sg.isObject() && sg.path("nodes").isObject();
        if (!hasGraph) {
            doc.put("version", "2.0");
            if (!doc.has("colour")) doc.put("colour", "#FFFFFF");
            doc.put("width", DEFAULT_WIDTH);     // the stub's 800x600 is a placeholder, not a chosen size
            doc.put("height", DEFAULT_HEIGHT);
            ObjectNode graph = doc.putObject("sceneGraph");
            graph.put("root", "root");
            ObjectNode root = F.objectNode();
            root.put("id", "root");
            root.put("type", "root");
            root.putNull("parent");
            root.putArray("children");
            root.set("transform", transform());
            root.putObject("properties");
            root.putObject("metadata").put("createdAt", now()).put("modifiedAt", now());
            graph.putObject("nodes").set("root", root);
        }
        if (!doc.path("layoutState").isObject()) doc.putObject("layoutState");
        if (doc.path("numCols").asInt(0) < 1) doc.put("numCols", 1);
        if (doc.path("numRows").asInt(0) < 1) doc.put("numRows", 1);
        if (!doc.path("settings").isObject()) {
            ObjectNode s = doc.putObject("settings");
            s.put("gap", 72);
            s.put("headerHeight", 72);
            s.put("contentMargin", 24);
        }
    }

    /**
     * A poster made from a placeholder template starts with an empty {@code layers} or {@code slides} array, an illustration's shape.
     * The renderer takes either to mean "illustration" and would then find no slides in the poster, so an empty one is removed.
     */
    public static void dropStrayLayers(ObjectNode doc) {
        for (String key : new String[] {"layers", "slides"}) {
            JsonNode v = doc.get(key);
            if (v != null && v.isArray() && v.isEmpty()) doc.remove(key);
        }
    }

    // ---- sections -----------------------------------------------------------------------------------------

    /** Placement of a new section. {@code nextTo} (an existing top-level section) splits that section; otherwise a full-width/height band is added at a canvas edge. */
    public Map<String, Object> addSection(ObjectNode doc, String kind, String headerText, String placement, String nextTo) {
        ObjectNode graph = (ObjectNode) doc.get("sceneGraph");
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        String rootId = graph.path("root").asText();

        int sections = 0;
        boolean hasTitle = false;
        for (JsonNode n : nodes) {
            String st = n.path("subType").asText("");
            if (st.equals("section") || st.equals("title")) sections++;
            if (st.equals("title")) hasTitle = true;
        }
        if (sections >= MAX_SECTIONS) throw new McpToolException("A poster can have at most " + MAX_SECTIONS + " sections.");
        if (kind.equals("title") && hasTitle) throw new McpToolException("This poster already has a title banner (only one is allowed).");

        Map<String, LayoutNode> layoutState = layoutOf(doc.get("layoutState"));
        SectionInsertion insertion;
        if (kind.equals("title") || layoutState.isEmpty()) {
            insertion = new SectionInsertion(layoutState.isEmpty() ? "empty" : "bottom", null, null, null, null);
        } else if (nextTo != null) {
            JsonNode target = nodes.get(nextTo);
            if (target == null || !layoutState.containsKey(nextTo) || !nextTo.equals(target.path("id").asText())) {
                throw new McpToolException("nextTo must be the id of an existing top-level section (see list_nodes).");
            }
            insertion = new SectionInsertion(placement, nextTo, List.of(nextTo), false, null);
        } else {
            insertion = new SectionInsertion(placement, null, new ArrayList<>(layoutState.keySet()), true, null);
        }

        String id = kind + "-" + System.currentTimeMillis() + "-" + suffix();
        InsertSectionResponse result = layout.applySectionInsertion(layoutState, doc.path("numCols").asInt(1), doc.path("numRows").asInt(1),
                insertion, id, kind);
        if (!result.isAllowed()) throw new McpToolException("The poster layout rejected that: " + result.getReason());

        // --- scene graph (createSectionSceneGraph) ---
        JsonNode settings = doc.path("settings");
        String[] theme = THEMES.getOrDefault(settings.path("themeName").asText(DEFAULT_THEME), THEMES.get(DEFAULT_THEME));
        String createdAt = now();
        ObjectNode section = F.objectNode();
        section.put("id", id);
        section.put("type", "group");
        section.put("subType", kind);
        section.put("parent", rootId);
        ArrayNode children = section.putArray("children");
        section.set("transform", simpleTransform());
        ObjectNode props = section.putObject("properties");
        if (kind.equals("title")) {
            props.put("fillColor", theme[0]);
            props.put("textColor", theme[2]);
            copyIfPresent(settings, "contentMargin", props);
        } else {
            props.put("fillColor", "#FFFFFF");
            props.put("headerColor", theme[1]);
            props.put("headerTextColor", theme[2]);
            copyIfPresent(settings, "headerHeight", props);
            copyIfPresent(settings, "contentMargin", props);
            String headerId = id + "-header";
            children.add(headerId);
            ObjectNode header = F.objectNode();
            header.put("id", headerId);
            header.put("type", "text");
            header.put("subType", "header");
            header.put("parent", id);
            header.putArray("children");
            header.set("transform", simpleTransform());
            header.set("properties", textProperties("header", headerText == null ? "HEADER" : headerText));
            header.putObject("metadata").put("createdAt", createdAt);
            nodes.set(headerId, header);
        }
        section.putObject("metadata").put("createdAt", createdAt);
        nodes.set(id, section);
        ((ArrayNode) nodes.get(rootId).get("children")).add(id);

        Map<String, LayoutNode> nextLayout = result.getLayoutState();
        if (kind.equals("title") && result.getNumRows() > 1) shrinkTitleBanner(nextLayout, id, result.getNumRows());
        doc.set("layoutState", mapper.valueToTree(nextLayout));
        doc.put("numCols", result.getNumCols());
        doc.put("numRows", result.getNumRows());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sectionId", id);
        if (!kind.equals("title")) out.put("headerId", id + "-header");
        out.put("kind", kind);
        return out;
    }

    /** A title banner is a slim strip, not a full grid row. */
    private static final double TITLE_SHARE = 0.15;

    /**
     * The layout engine gives the title one whole grid row, so on a 2-row poster the banner would be half the page. The
     * editor lets users resize rows into fractions (the same fractional spans splits produce), so give the banner about
     * {@value #TITLE_SHARE} of the height and share the rest between the other rows, keeping the grid size and an exact
     * tiling (no gaps, no overlaps).
     */
    private static void shrinkTitleBanner(Map<String, LayoutNode> layoutState, String titleId, int numRows) {
        LayoutNode title = layoutState.get(titleId);
        if (title == null) return;
        double titleSpan = round(TITLE_SHARE * numRows);
        double k = (numRows - titleSpan) / (numRows - 1.0);
        for (LayoutNode n : layoutState.values()) {
            if (n == title) continue;
            n.setRow(round(titleSpan + (n.getRow() - 1.0) * k));
            n.setRowSpan(round(n.getRowSpan() * k));
        }
        title.setRowSpan(titleSpan);
    }

    private static double round(double d) {
        return Math.round(d * 1_000_000_000.0) / 1_000_000_000.0;
    }

    // ---- content ----------------------------------------------------------------------------------------------

    /** Adds a text (or caption) block at the bottom of a section's content area (insertContent). */
    public Map<String, Object> addText(ObjectNode doc, String sectionId, String kind, String text) {
        return insertBlock(doc, sectionId, kind, "text", parent -> {
            ObjectNode textProps = textProperties(kind, text);
            if (parent.path("subType").asText().equals("title")) {
                // The banner is a dark theme colour: black default text would be invisible on it, so use its contrast colour.
                textProps.put("textColor", parent.path("properties").path("textColor").asText("#FFFFFF"));
                textProps.put("textAlign", "center");
                textProps.put("verticalAlign", "middle");
                if (kind.equals("text")) textProps.put("fontSize", 96);
            }
            return textProps;
        });
    }

    /**
     * Adds an image frame (an {@code imageContainer}) already showing {@code url} at the bottom of a section's content area,
     * as the editor's "Add image" does. {@code fit} is how the picture sits in the frame: contain (all visible, default),
     * cover (fills, may crop) or fill (stretches).
     */
    public Map<String, Object> addImage(ObjectNode doc, String sectionId, String fileId, String url, int pxW, int pxH, String fit) {
        Map<String, Object> out = insertBlock(doc, sectionId, "imageContainer", "group", parent -> {
            ObjectNode p = F.objectNode();
            p.put("fillColor", "transparent");
            p.put("url", url);
            p.put("fileId", fileId);
            if (pxW > 0 && pxH > 0) {
                p.put("imagePxW", pxW);
                p.put("imagePxH", pxH);
            }
            p.put("objectFit", fit);
            return p;
        });
        out.put("fileId", fileId);
        return out;
    }

    private interface PropsBuilder {
        ObjectNode build(JsonNode parent);
    }

    private Map<String, Object> insertBlock(ObjectNode doc, String sectionId, String kind, String type, PropsBuilder propsBuilder) {
        ObjectNode nodes = (ObjectNode) doc.path("sceneGraph").get("nodes");
        JsonNode found = nodes.get(sectionId);
        if (found == null || !found.isObject() || !(found.path("subType").asText().equals("section") || found.path("subType").asText().equals("title"))) {
            throw new McpToolException("sectionId must be the id of a section or title banner (see list_nodes).");
        }
        ObjectNode parent = (ObjectNode) found;
        List<String> childSubTypes = new ArrayList<>();
        for (JsonNode c : parent.path("children")) {
            String st = nodes.path(c.asText()).path("subType").asText(null);
            if (st != null) childSubTypes.add(st);
        }
        if (childSubTypes.stream().filter(s -> !s.equals("header")).count() >= MAX_CONTENT_PER_SECTION) {
            throw new McpToolException("A section can hold at most " + MAX_CONTENT_PER_SECTION + " blocks.");
        }
        if (!layout.canDrop(parent.path("subType").asText(), kind, childSubTypes)) {
            throw new McpToolException("A " + kind + " block cannot be added to this " + parent.path("subType").asText() + ".");
        }

        ObjectNode props = parent.withObjectProperty("properties");
        Map<String, LayoutNode> contentLayout = layoutOf(props.get("contentLayoutState"));
        SectionInsertion insertion = contentLayout.isEmpty()
                ? new SectionInsertion("empty", null, null, null, null)
                : new SectionInsertion("bottom", null, new ArrayList<>(contentLayout.keySet()), true, null);
        String id = kind + "-" + System.currentTimeMillis() + "-" + suffix();
        InsertSectionResponse result = layout.applySectionInsertion(contentLayout, props.path("contentNumCols").asInt(1),
                props.path("contentNumRows").asInt(1), insertion, id, kind);
        if (!result.isAllowed()) throw new McpToolException("The poster layout rejected that: " + result.getReason());

        ObjectNode block = F.objectNode();
        block.put("id", id);
        block.put("type", type);
        block.put("subType", kind);
        block.put("parent", sectionId);
        block.putArray("children");
        block.set("transform", simpleTransform());
        block.set("properties", propsBuilder.build(parent));
        block.putObject("metadata").put("createdAt", now());
        nodes.set(id, block);

        ((ArrayNode) parent.get("children")).add(id);
        props.set("contentLayoutState", mapper.valueToTree(result.getLayoutState()));
        props.put("contentNumCols", result.getNumCols());
        props.put("contentNumRows", result.getNumRows());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("blockId", id);
        out.put("sectionId", sectionId);
        out.put("kind", kind);
        return out;
    }

    // ---- styling ---------------------------------------------------------------------------------------------------

    /** Poster themes the editor offers (Poster settings > Color theme), sorted. */
    public static final List<String> THEME_NAMES = THEMES.keySet().stream().sorted().toList();
    private static final double PX_PER_INCH = 96;

    /** One side's fine-tuning in {@code borderInsets} / {@code headerBorderInsets}. */
    public static final List<ToolArg> BORDER_INSET_ITEM = List.of(
            ToolArg.requiredEnum("side", "Which side of the border", "top", "bottom", "left", "right"),
            ToolArg.number("start", "Shorten this side from its start (left/top end) by this % (negative lengthens past the corner)", -100, 100, false),
            ToolArg.number("end", "Shorten this side from its end (right/bottom end) by this % (negative lengthens past the corner)", -100, 100, false));

    /** Per-node style fields for {@code style_poster_node}; sizes are in inches, as in the editor. */
    public static final List<ToolArg> NODE_STYLE_ITEM = List.of(
            ToolArg.id("nodeId", "The section, title banner, header, text/caption block or image frame (from list_nodes)", true),
            ToolArg.color("background", "Background colour (#RRGGBB; #RRGGBB00 = transparent). On a header it colours the header bar"),
            ToolArg.color("headerColor", "Sections only: the header bar colour"),
            ToolArg.color("headerTextColor", "Sections only: the header text colour"),
            ToolArg.number("padding", "Text, caption and header blocks: space between the box edge and its text, in inches (0-1)", 0, 1, false),
            ToolArg.number("paddingTop", "Like `padding` but only the top (inches, 0-1); overrides `padding` for that side", 0, 1, false),
            ToolArg.number("paddingRight", "Only the right side (inches, 0-1)", 0, 1, false),
            ToolArg.number("paddingBottom", "Only the bottom side (inches, 0-1)", 0, 1, false),
            ToolArg.number("paddingLeft", "Only the left side (inches, 0-1)", 0, 1, false),
            ToolArg.number("contentMargin", "Sections and the title banner: space around the blocks inside, in inches (0-2)", 0, 2, false),
            ToolArg.number("headerHeight", "Sections only: header bar height in inches (0.3-5)", 0.3, 5, false),
            ToolArg.enumOf("fit", "Image frames only: contain (whole picture visible), cover (fills, may crop) or fill (stretches)", null, "contain", "cover", "fill"),
            ToolArg.number("imageOffsetX", "Image frames only: shift the picture inside its frame sideways, -500 to 500 (the editor's Offset X; positive = right)", -500, 500, false),
            ToolArg.number("imageOffsetY", "Image frames only: shift the picture inside its frame up/down, -500 to 500 (the editor's Offset Y; positive = down)", -500, 500, false),
            ToolArg.number("imageScale", "Image frames only: zoom the picture inside its frame, 0.1 to 5 (1 = no zoom; the editor's Image size). Use with imageOffsetX/Y to crop to a region", 0.1, 5, false),
            ToolArg.color("borderColor", "Sections and the title banner: border colour (#RRGGBB00 = no visible border)"),
            ToolArg.number("borderWidth", "Sections and the title banner: border width in px, 0-10 (sections default to 1, the title banner to 0)", 0, 10, false),
            ToolArg.stringList("borderEdges", "Sections and the title banner: which sides get a border, any of top, bottom, left, right (an empty list = no border)", 4, 6),
            ToolArg.objectList("borderInsets", "Sections and the title banner: shorten or lengthen one border side, like the editor's Fine-tune edges (start/end are % of that side, -100 to 100)",
                    0, 4, BORDER_INSET_ITEM),
            ToolArg.color("headerBorderColor", "Sections (or their header): border colour of the header bar (default transparent)"),
            ToolArg.number("headerBorderWidth", "Sections (or their header): header-bar border width in px, 0-10", 0, 10, false),
            ToolArg.stringList("headerBorderEdges", "Sections (or their header): which sides of the header bar get a border, any of top, bottom, left, right", 4, 6),
            ToolArg.objectList("headerBorderInsets", "Sections (or their header): Fine-tune edges for the header bar border", 0, 4, BORDER_INSET_ITEM),
            ToolArg.number("sectionGap", "Sections and the title banner: this section's own gap to its neighbours in inches, 0-2 (overrides the poster's Section gap for it)", 0, 2, false));

    /** Poster-wide style fields for {@code style_poster}. */
    public static final List<ToolArg> POSTER_STYLE_ARGS = List.of(
            ToolArg.enumOf("theme", "Apply one of the editor's colour themes to every section and the title banner (resets their colours; give the other fields below too to override parts)",
                    null, THEME_NAMES.toArray(new String[0])),
            ToolArg.color("backgroundColor", "The poster canvas colour behind the sections"),
            ToolArg.color("sectionBackground", "Background of every section panel"),
            ToolArg.color("headerColor", "Header bar colour of every section"),
            ToolArg.color("headerTextColor", "Header text colour of every section"),
            ToolArg.color("titleBackground", "Title banner colour"),
            ToolArg.color("titleTextColor", "Text colour inside the title banner"),
            ToolArg.number("sectionGap", "Gap between sections and from the poster edge, in inches (0-2)", 0, 2, false),
            ToolArg.number("contentMargin", "Space around the blocks inside every section, in inches (0-2)", 0, 2, false),
            ToolArg.number("headerHeight", "Header bar height of every section, in inches (0.3-5)", 0.3, 5, false),
            ToolArg.color("textBackground", "Background behind every text and caption block (#RRGGBB00 = none)"),
            ToolArg.number("textPadding", "Padding inside every text and caption block on all four sides, in inches (0-1)", 0, 1, false),
            ToolArg.number("textPaddingX", "Left and right padding inside every text and caption block, in inches (0-1); overrides textPadding for those sides", 0, 1, false),
            ToolArg.number("textPaddingY", "Top and bottom padding inside every text and caption block, in inches (0-1); overrides textPadding for those sides", 0, 1, false));

    private static String colour(String c) {
        return c.length() == 9 && c.endsWith("00") ? "transparent" : c;
    }

    private static ObjectNode nodesOf(ObjectNode doc) {
        JsonNode sg = doc.get("sceneGraph");
        if (sg == null || !sg.path("nodes").isObject()) {
            throw new McpToolException("This poster has no content yet. Build its layout with add_poster_section first.");
        }
        return (ObjectNode) sg.get("nodes");
    }

    private static List<ObjectNode> bySubType(ObjectNode nodes, String... subTypes) {
        List<String> wanted = List.of(subTypes);
        List<ObjectNode> out = new ArrayList<>();
        nodes.fields().forEachRemaining(e -> {
            if (e.getValue() instanceof ObjectNode n && wanted.contains(n.path("subType").asText())) out.add(n);
        });
        return out;
    }

    private static void setPadding(ObjectNode props, double inches) {
        double px = inches * PX_PER_INCH;
        props.put("paddingTop", px);
        props.put("paddingRight", px);
        props.put("paddingBottom", px);
        props.put("paddingLeft", px);
    }

    /** A section's header text is drawn in the header block's own textColor when it has one, so it has to follow the section's. */
    private static void setHeaderText(ObjectNode nodes, ObjectNode section, String color) {
        section.withObject("properties").put("headerTextColor", color);
        JsonNode headerId = null;
        for (JsonNode c : section.path("children")) {
            if ("header".equals(nodes.path(c.asText()).path("subType").asText())) headerId = c;
        }
        if (headerId != null && nodes.get(headerId.asText()) instanceof ObjectNode header) header.withObject("properties").put("textColor", color);
    }

    private static void setTitleText(ObjectNode nodes, ObjectNode title, String color) {
        title.withObject("properties").put("textColor", color);
        for (JsonNode c : title.path("children")) {
            if (nodes.get(c.asText()) instanceof ObjectNode child && "text".equals(child.path("type").asText())) {
                child.withObject("properties").put("textColor", color);
            }
        }
    }

    /**
     * Poster-wide styling, the editor's own operations: Poster settings (theme = UPDATE_POSTER_THEME, section margin, content margin and
     * header height with their bulk apply) and the canvas colour, plus bulk colour/padding for sections, banners and text blocks.
     * The theme is applied first so the other fields can override parts of it.
     */
    public Map<String, Object> stylePoster(ObjectNode doc, ToolArgs a) {
        ObjectNode nodes = nodesOf(doc);
        List<ObjectNode> sections = bySubType(nodes, "section");
        List<ObjectNode> titles = bySubType(nodes, "title");
        // Text on the title banner sits on the banner's own colour, so the bulk text background / padding leaves it alone.
        List<ObjectNode> blocks = bySubType(nodes, "text", "caption").stream()
                .filter(n -> !"title".equals(nodes.path(n.path("parent").asText()).path("subType").asText())).toList();
        List<String> applied = new ArrayList<>();
        ObjectNode settings = doc.path("settings").isObject() ? (ObjectNode) doc.get("settings") : doc.putObject("settings");

        if (a.has("theme")) {
            String name = a.str("theme");
            String[] t = THEMES.get(name);
            if (t == null) throw new McpToolException("Unknown theme. Choose one of: " + String.join(", ", THEME_NAMES) + ".");
            for (ObjectNode sec : sections) {
                ObjectNode p = sec.withObject("properties");
                p.put("fillColor", "#FFFFFF");
                p.put("headerColor", t[1]);
                setHeaderText(nodes, sec, t[2]);
            }
            for (ObjectNode title : titles) {
                title.withObject("properties").put("fillColor", t[0]);
                setTitleText(nodes, title, t[2]);
            }
            doc.put("colour", "#FFFFFF");
            settings.put("themeName", name);
            applied.add("theme");
        }
        if (a.has("backgroundColor")) {
            doc.put("colour", colour(a.str("backgroundColor")));
            applied.add("backgroundColor");
        }
        if (a.has("sectionBackground")) {
            sections.forEach(n -> n.withObject("properties").put("fillColor", colour(a.str("sectionBackground"))));
            applied.add("sectionBackground");
        }
        if (a.has("headerColor")) {
            sections.forEach(n -> n.withObject("properties").put("headerColor", colour(a.str("headerColor"))));
            applied.add("headerColor");
        }
        if (a.has("headerTextColor")) {
            sections.forEach(n -> setHeaderText(nodes, n, a.str("headerTextColor")));
            applied.add("headerTextColor");
        }
        if (a.has("titleBackground")) {
            titles.forEach(n -> n.withObject("properties").put("fillColor", colour(a.str("titleBackground"))));
            applied.add("titleBackground");
        }
        if (a.has("titleTextColor")) {
            titles.forEach(n -> setTitleText(nodes, n, a.str("titleTextColor")));
            applied.add("titleTextColor");
        }
        if (a.has("sectionGap")) {
            settings.put("gap", a.number("sectionGap") * PX_PER_INCH);
            applied.add("sectionGap");
        }
        if (a.has("contentMargin")) {
            double px = a.number("contentMargin") * PX_PER_INCH;
            settings.put("contentMargin", px);
            sections.forEach(n -> n.withObject("properties").put("contentMargin", px));
            titles.forEach(n -> n.withObject("properties").put("contentMargin", px));
            applied.add("contentMargin");
        }
        if (a.has("headerHeight")) {
            double px = a.number("headerHeight") * PX_PER_INCH;
            settings.put("headerHeight", px);
            sections.forEach(n -> n.withObject("properties").put("headerHeight", px));
            applied.add("headerHeight");
        }
        if (a.has("textBackground")) {
            blocks.forEach(n -> n.withObject("properties").put("backgroundFill", colour(a.str("textBackground"))));
            applied.add("textBackground");
        }
        if (a.has("textPadding")) {
            blocks.forEach(n -> setPadding(n.withObject("properties"), a.number("textPadding")));
            applied.add("textPadding");
        }
        if (a.has("textPaddingX")) {
            double px = a.number("textPaddingX") * PX_PER_INCH;
            blocks.forEach(n -> n.withObject("properties").put("paddingLeft", px).put("paddingRight", px));
            applied.add("textPaddingX");
        }
        if (a.has("textPaddingY")) {
            double px = a.number("textPaddingY") * PX_PER_INCH;
            blocks.forEach(n -> n.withObject("properties").put("paddingTop", px).put("paddingBottom", px));
            applied.add("textPaddingY");
        }
        if (applied.isEmpty()) throw new McpToolException("Give at least one style field (theme, backgroundColor, sectionBackground, textPadding, ...).");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("applied", applied);
        out.put("sections", sections.size());
        out.put("titleBanners", titles.size());
        out.put("textBlocks", blocks.size());
        return out;
    }

    /** Styles one node of a poster (see {@link #NODE_STYLE_ITEM}); throws a fixable message for a field that does not apply to that kind of node. */
    public String styleNode(ObjectNode doc, ToolArgs u) {
        ObjectNode nodes = nodesOf(doc);
        String id = u.str("nodeId");
        if (!(nodes.get(id) instanceof ObjectNode node)) throw new McpToolException("Node not found: " + id + ". Use list_nodes for ids.");
        String kind = node.path("subType").asText("");
        ObjectNode props = node.withObject("properties");
        int given = 0;
        for (ToolArg declared : NODE_STYLE_ITEM) if (!declared.name().equals("nodeId") && u.has(declared.name())) given++;
        if (given == 0) throw new McpToolException("No style given for node " + id + ".");

        for (ToolArg declared : NODE_STYLE_ITEM) {
            String f = declared.name();
            if (f.equals("nodeId") || !u.has(f)) continue;
            boolean ok = switch (f) {
                case "background" -> List.of("section", "title", "header", "text", "caption", "imageContainer").contains(kind);
                case "headerColor", "headerTextColor", "headerHeight" -> kind.equals("section");
                case "contentMargin" -> kind.equals("section") || kind.equals("title");
                case "padding", "paddingTop", "paddingRight", "paddingBottom", "paddingLeft" -> List.of("header", "text", "caption").contains(kind);
                case "fit", "imageOffsetX", "imageOffsetY", "imageScale" -> kind.equals("imageContainer");
                case "borderColor", "borderWidth", "borderEdges", "borderInsets", "sectionGap" -> kind.equals("section") || kind.equals("title");
                case "headerBorderColor", "headerBorderWidth", "headerBorderEdges", "headerBorderInsets" -> kind.equals("section") || kind.equals("header");
                default -> false;
            };
            if (!ok) throw new McpToolException("'" + f + "' does not apply to a " + (kind.isEmpty() ? node.path("type").asText() : kind) + " (node " + id + ").");
        }

        if (u.has("background")) {
            String c = colour(u.str("background"));
            switch (kind) {
                case "text", "caption" -> props.put("backgroundFill", c);
                case "header" -> {
                    // the header bar is painted from its section
                    if (!(nodes.get(node.path("parent").asText()) instanceof ObjectNode sec)) throw new McpToolException("This header has no section.");
                    sec.withObject("properties").put("headerColor", c);
                }
                default -> props.put("fillColor", c);
            }
        }
        if (u.has("headerColor")) props.put("headerColor", colour(u.str("headerColor")));
        if (u.has("headerTextColor")) setHeaderText(nodes, node, u.str("headerTextColor"));
        if (u.has("padding")) setPadding(props, u.number("padding"));
        for (String side : new String[] {"paddingTop", "paddingRight", "paddingBottom", "paddingLeft"}) {
            if (u.has(side)) props.put(side, u.number(side) * PX_PER_INCH);   // a single side overrides `padding`
        }
        if (u.has("contentMargin")) props.put("contentMargin", u.number("contentMargin") * PX_PER_INCH);
        if (u.has("headerHeight")) props.put("headerHeight", u.number("headerHeight") * PX_PER_INCH);
        if (u.has("fit")) props.put("objectFit", u.str("fit"));
        if (u.has("imageOffsetX")) props.put("imageOffsetX", u.number("imageOffsetX"));
        if (u.has("imageOffsetY")) props.put("imageOffsetY", u.number("imageOffsetY"));
        if (u.has("imageScale")) props.put("imageScale", u.number("imageScale"));
        if (u.has("sectionGap")) props.put("sectionGap", u.number("sectionGap") * PX_PER_INCH);
        applyBorder(props, "border", u);
        // a header's border is stored on its section (the editor's header panel writes to the parent)
        ObjectNode headerHost = props;
        if (kind.equals("header")) {
            if (!(nodes.get(node.path("parent").asText()) instanceof ObjectNode sec)) throw new McpToolException("This header has no section.");
            headerHost = sec.withObject("properties");
        }
        applyBorder(headerHost, "headerBorder", u);
        return id;
    }

    private static final List<String> SIDES = List.of("top", "bottom", "left", "right");

    /** borderColor/Width/Edges/Insets (prefix "border") or the header bar's headerBorder* equivalents, as the editor's Border panel writes them. */
    private static void applyBorder(ObjectNode props, String prefix, ToolArgs u) {
        if (u.has(prefix + "Color")) props.put(prefix + "Color", colour(u.str(prefix + "Color")));
        if (u.has(prefix + "Width")) props.put(prefix + "Width", u.number(prefix + "Width"));
        if (u.has(prefix + "Edges")) {
            ArrayNode edges = props.putArray(prefix + "Edges");
            for (String e : u.strings(prefix + "Edges")) {
                if (!SIDES.contains(e)) throw new McpToolException("'" + prefix + "Edges' may only contain top, bottom, left, right (got '" + e + "').");
                boolean dup = false;
                for (JsonNode x : edges) dup |= x.asText().equals(e);
                if (!dup) edges.add(e);
            }
        }
        if (u.has(prefix + "Insets")) {
            for (ToolArgs inset : u.list(prefix + "Insets")) {
                String side = inset.str("side");
                String cap = Character.toUpperCase(side.charAt(0)) + side.substring(1);
                if (inset.has("start")) props.put(prefix + cap + "InsetStart", inset.number("start"));
                if (inset.has("end")) props.put(prefix + cap + "InsetEnd", inset.number("end"));
            }
        }
    }

    // ---- removal ---------------------------------------------------------------------------------------------------

    /** Removes a top-level section (with everything in it) or a text/caption block, healing the layout around the gap (DELETE_NODE). */
    public Map<String, Object> removeNode(ObjectNode doc, String nodeId) {
        ObjectNode graph = (ObjectNode) doc.get("sceneGraph");
        ObjectNode nodes = (ObjectNode) graph.get("nodes");
        String rootId = graph.path("root").asText();
        JsonNode found = nodes.get(nodeId);
        if (found == null || !found.isObject()) throw new McpToolException("Node not found: " + nodeId + ". Use list_nodes for ids.");
        if (nodeId.equals(rootId)) throw new McpToolException("The poster root cannot be removed.");
        String subType = found.path("subType").asText("");

        String parentId = found.path("parent").asText(null);
        JsonNode parent = parentId == null ? null : nodes.get(parentId);
        int removed;
        if (subType.equals("header")) {
            // The editor's Delete on a header (DELETE_NODE): the node goes and the section's headerHeight becomes 0, so the colour bar
            // disappears and the content fills the space. add_poster_header brings it back.
            if (!(parent instanceof ObjectNode section)) throw new McpToolException("This header has no section.");
            removeFrom((ArrayNode) section.get("children"), nodeId);
            section.withObjectProperty("properties").put("headerHeight", 0);
            removed = deleteRecursively(nodes, nodeId);
        } else if (rootId.equals(parentId)) {
            if (!subType.equals("section") && !subType.equals("title")) throw new McpToolException("Only sections and text blocks can be removed.");
            Map<String, LayoutNode> ls = layoutOf(doc.get("layoutState"));
            LayoutNode deleted = ls.get(nodeId);
            Map<String, LayoutNode> healed;
            if (deleted != null) {
                healed = layout.healLayoutState(ls, deleted);
            } else {
                healed = new LinkedHashMap<>(ls);
                healed.remove(nodeId);
            }
            ArrayNode rootKids = (ArrayNode) nodes.get(rootId).get("children");
            removeFrom(rootKids, nodeId);
            removed = deleteRecursively(nodes, nodeId);
            doc.set("layoutState", mapper.valueToTree(healed));
        } else if (parent != null && parent.path("properties").path("contentLayoutState").isObject()) {
            if (!subType.equals("text") && !subType.equals("caption") && !subType.equals("imageContainer")) {
                throw new McpToolException("Only sections, text blocks and images can be removed.");
            }
            ObjectNode parentNode = (ObjectNode) parent;
            removed = 0;
            if (subType.equals("imageContainer")) {
                // captions attached to a picture (ATTACH_CAPTION) go with it; the caption is healed away first so the picture takes its space back
                for (String captionId : attachedCaptionIds(nodes, parentNode, nodeId)) removed += removeContentBlock(nodes, parentNode, captionId);
            }
            removed += removeContentBlock(nodes, parentNode, nodeId);
        } else {
            throw new McpToolException("This object cannot be removed through MCP.");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("removedNodes", removed);
        out.put("kind", subType);
        return out;
    }

    /** Removes one content block from its section, healing the section's content layout around the gap. Returns the nodes removed. */
    private int removeContentBlock(ObjectNode nodes, ObjectNode parentNode, String blockId) {
        ObjectNode props = parentNode.withObjectProperty("properties");
        Map<String, LayoutNode> contentLayout = layoutOf(props.get("contentLayoutState"));
        LayoutNode deleted = contentLayout.get(blockId);
        Map<String, LayoutNode> healed;
        if (deleted != null) {
            healed = layout.healLayoutState(contentLayout, deleted);
        } else {
            healed = new LinkedHashMap<>(contentLayout);
            healed.remove(blockId);
        }
        props.set("contentLayoutState", mapper.valueToTree(healed));
        removeFrom((ArrayNode) parentNode.get("children"), blockId);
        return deleteRecursively(nodes, blockId);
    }

    /** Captions in this section that were attached to the given picture (getAttachedCaptionIds in posterReducer.js). */
    private static List<String> attachedCaptionIds(ObjectNode nodes, JsonNode section, String imageId) {
        List<String> ids = new ArrayList<>();
        for (JsonNode c : section.path("children")) {
            JsonNode child = nodes.path(c.asText());
            if ("caption".equals(child.path("subType").asText()) && imageId.equals(child.path("properties").path("imageId").asText(null))) ids.add(c.asText());
        }
        return ids;
    }

    // ---- headers and captions ---------------------------------------------------------------------------------------

    /** Puts a header bar back on a section whose header was removed (the editor's content menu > Header, insertContent 'header'). */
    public Map<String, Object> addHeader(ObjectNode doc, String sectionId, String text) {
        ObjectNode nodes = nodesOf(doc);
        if (!(nodes.get(sectionId) instanceof ObjectNode section) || !"section".equals(section.path("subType").asText())) {
            throw new McpToolException("sectionId must be the id of a section (a title banner has no header bar). See list_nodes.");
        }
        for (JsonNode c : section.path("children")) {
            if ("header".equals(nodes.path(c.asText()).path("subType").asText())) {
                throw new McpToolException("That section already has a header; change its wording with update_nodes.");
            }
        }
        String headerId = sectionId + "-header";
        if (nodes.has(headerId)) headerId = "header-" + System.currentTimeMillis() + "-" + suffix();
        ObjectNode props = section.withObjectProperty("properties");
        ObjectNode header = F.objectNode();
        header.put("id", headerId);
        header.put("type", "text");
        header.put("subType", "header");
        header.put("parent", sectionId);
        header.putArray("children");
        header.set("transform", simpleTransform());
        ObjectNode hp = textProperties("header", text == null || text.isBlank() ? "HEADER" : text);
        if (props.hasNonNull("headerTextColor")) hp.put("textColor", props.get("headerTextColor").asText());
        header.set("properties", hp);
        header.putObject("metadata").put("createdAt", now());
        nodes.set(headerId, header);

        ArrayNode kids = F.arrayNode();
        kids.add(headerId);
        for (JsonNode c : section.path("children")) kids.add(c);
        section.set("children", kids);
        double fallback = doc.path("settings").path("headerHeight").asDouble(72);
        props.put("headerHeight", fallback > 0 ? fallback : 72);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("headerId", headerId);
        out.put("sectionId", sectionId);
        return out;
    }

    /**
     * The editor's "Add caption" on a picture (ATTACH_CAPTION): the picture's own cell is split in half and the lower half
     * becomes a caption tied to that picture, so the pair stays together and the caption leaves with it.
     */
    public Map<String, Object> attachCaption(ObjectNode doc, String imageId, String text) {
        ObjectNode nodes = nodesOf(doc);
        if (!(nodes.get(imageId) instanceof ObjectNode image) || !"imageContainer".equals(image.path("subType").asText())) {
            throw new McpToolException("imageId must be the id of a picture frame (see list_nodes).");
        }
        if (!(nodes.get(image.path("parent").asText()) instanceof ObjectNode section) || !section.path("properties").path("contentLayoutState").isObject()) {
            throw new McpToolException("That picture is not inside a section.");
        }
        if (!attachedCaptionIds(nodes, section, imageId).isEmpty()) throw new McpToolException("That picture already has a caption; change its wording with update_nodes.");
        ObjectNode props = section.withObjectProperty("properties");
        Map<String, LayoutNode> cl = layoutOf(props.get("contentLayoutState"));
        LayoutNode cell = cl.get(imageId);
        if (cell == null) throw new McpToolException("That picture has no place in its section's layout.");
        if (cell.getRowSpan() < 1 - 0.001) throw new McpToolException("That picture's frame is too short to share with a caption; give it more room first (resize_poster_blocks).");

        double top = Math.max(0.5, cell.getRowSpan() / 2);
        double bottom = Math.max(0.5, cell.getRowSpan() - top);
        String captionId = "caption-" + System.currentTimeMillis() + "-" + suffix();
        double imageRow = cell.getRow();
        double imageCol = cell.getCol();
        double imageColSpan = cell.getColSpan();
        cell.setRowSpan(round(top));
        cl.put(captionId, new LayoutNode(captionId, round(imageRow + top), imageCol, round(bottom), imageColSpan));

        ObjectNode caption = F.objectNode();
        caption.put("id", captionId);
        caption.put("type", "text");
        caption.put("subType", "caption");
        caption.put("parent", section.path("id").asText());
        caption.putArray("children");
        caption.set("transform", simpleTransform());
        ObjectNode cp = textProperties("caption", text == null ? "" : text);
        cp.put("imageId", imageId);
        caption.set("properties", cp);
        caption.putObject("metadata").put("createdAt", now());
        nodes.set(captionId, caption);

        ArrayNode kids = F.arrayNode();
        for (JsonNode c : section.path("children")) {
            kids.add(c);
            if (imageId.equals(c.asText())) kids.add(captionId);
        }
        section.set("children", kids);
        props.set("contentLayoutState", mapper.valueToTree(cl));

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("captionId", captionId);
        out.put("imageId", imageId);
        return out;
    }

    /** "Change image": points an existing picture frame at a new picture, keeping its fit, zoom and offset. */
    public Map<String, Object> replaceImage(ObjectNode doc, String frameId, String fileId, String url, int pxW, int pxH) {
        ObjectNode nodes = nodesOf(doc);
        if (!(nodes.get(frameId) instanceof ObjectNode frame) || !"imageContainer".equals(frame.path("subType").asText())) {
            throw new McpToolException("replaceNodeId must be the id of a picture frame (see list_nodes).");
        }
        ObjectNode p = frame.withObjectProperty("properties");
        p.put("url", url);
        p.put("fileId", fileId);
        if (pxW > 0 && pxH > 0) {
            p.put("imagePxW", pxW);
            p.put("imagePxH", pxH);
        } else {
            p.remove("imagePxW");
            p.remove("imagePxH");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("blockId", frameId);
        out.put("sectionId", frame.path("parent").asText());
        out.put("kind", "imageContainer");
        out.put("replaced", true);
        out.put("fileId", fileId);
        return out;
    }

    // ---- canvas (the bar under the poster) ------------------------------------------------------------------------

    /** One entry of the editor's Presets menu (CanvasSettings.jsx POSTER_PRESETS). */
    public record CanvasPreset(String id, String label, String category, double width, double height, String unit) { }

    public static final List<CanvasPreset> CANVAS_PRESETS = List.of(
            new CanvasPreset("24x36in", "24 \u00d7 36 in", "Standard Portrait", 24, 36, "in"),
            new CanvasPreset("36x48in", "36 \u00d7 48 in", "Standard Portrait", 36, 48, "in"),
            new CanvasPreset("A0-portrait", "A0 \u2013 841 \u00d7 1189 mm", "Standard Portrait", 841, 1189, "mm"),
            new CanvasPreset("A1-portrait", "A1 \u2013 594 \u00d7 841 mm", "Standard Portrait", 594, 841, "mm"),
            new CanvasPreset("48x36in", "48 \u00d7 36 in", "Standard Landscape", 48, 36, "in"),
            new CanvasPreset("56x36in", "56 \u00d7 36 in", "Standard Landscape", 56, 36, "in"),
            new CanvasPreset("60x36in", "60 \u00d7 36 in", "Standard Landscape", 60, 36, "in"),
            new CanvasPreset("A0-landscape", "A0 Landscape \u2013 1189 \u00d7 841 mm", "Standard Landscape", 1189, 841, "mm"),
            new CanvasPreset("20x30in", "20 \u00d7 30 in", "Other Common Sizes", 20, 30, "in"),
            new CanvasPreset("30x40in", "30 \u00d7 40 in", "Other Common Sizes", 30, 40, "in"),
            new CanvasPreset("42x60in", "42 \u00d7 60 in", "Other Common Sizes", 42, 60, "in"),
            new CanvasPreset("B0-portrait", "B0 \u2013 1000 \u00d7 1414 mm", "Other Common Sizes", 1000, 1414, "mm"),
            new CanvasPreset("B1-portrait", "B1 \u2013 707 \u00d7 1000 mm", "Other Common Sizes", 707, 1000, "mm"));
    public static final List<String> CANVAS_PRESET_IDS = CANVAS_PRESETS.stream().map(CanvasPreset::id).toList();
    public static final List<String> CANVAS_UNITS = List.of("in", "cm", "mm", "px");
    /** The editor's Aspect menu (ASPECT_PRESETS), width : height. */
    private static final Map<String, Double> ASPECTS = Map.of("16:9", 16.0 / 9, "10:7", 10.0 / 7, "4:3", 4.0 / 3, "1:1", 1.0, "2:3", 2.0 / 3);
    public static final List<String> ASPECT_IDS = List.of("16:9", "10:7", "4:3", "1:1", "2:3");
    /** The editor floors a side at 90 px; the ceiling keeps one render from needing gigabytes. */
    public static final double MIN_CANVAS_PX = 90;
    public static final double MAX_CANVAS_PX = 20000;

    static double toPx(double value, String unit) {
        return switch (unit) {
            case "px" -> value;
            case "in" -> value * PX_PER_INCH;
            case "cm" -> value / 2.54 * PX_PER_INCH;
            case "mm" -> value / 25.4 * PX_PER_INCH;
            default -> throw new McpToolException("unit must be one of " + CANVAS_UNITS + ".");
        };
    }

    private static double round2(double d) {
        return Math.round(d * 100.0) / 100.0;
    }

    /** The poster size as the editor's canvas bar shows it. */
    public static Map<String, Object> canvasSummary(ObjectNode doc) {
        double w = doc.path("width").asDouble(DEFAULT_WIDTH);
        double h = doc.path("height").asDouble(DEFAULT_HEIGHT);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("widthPx", round2(w));
        m.put("heightPx", round2(h));
        m.put("widthIn", round2(w / PX_PER_INCH));
        m.put("heightIn", round2(h / PX_PER_INCH));
        m.put("widthCm", round2(w / PX_PER_INCH * 2.54));
        m.put("heightCm", round2(h / PX_PER_INCH * 2.54));
        m.put("typeScaleVs48in", round2(w / DEFAULT_WIDTH));
        for (CanvasPreset p : CANVAS_PRESETS) {
            if (Math.abs(toPx(p.width(), p.unit()) - w) < 1 && Math.abs(toPx(p.height(), p.unit()) - h) < 1) m.put("preset", p.id());
        }
        return m;
    }

    /**
     * The canvas bar: size from a preset, or width/height in a unit (optionally with an aspect ratio), plus the canvas colour.
     * Like the editor (UPDATE_CANVA_SIZE) this only changes the canvas: sections keep their proportions but every font size,
     * padding and gap is in pixels and does NOT scale, so type needs re-checking afterwards.
     */
    public Map<String, Object> setCanvas(ObjectNode doc, ToolArgs a) {
        double w = doc.path("width").asDouble(DEFAULT_WIDTH);
        double h = doc.path("height").asDouble(DEFAULT_HEIGHT);
        boolean sized = a.has("preset") || a.has("width") || a.has("height") || a.has("aspect");
        if (a.has("preset")) {
            CanvasPreset p = CANVAS_PRESETS.stream().filter(x -> x.id().equals(a.str("preset"))).findFirst()
                    .orElseThrow(() -> new McpToolException("Unknown preset. Choose one of: " + String.join(", ", CANVAS_PRESET_IDS) + "."));
            w = toPx(p.width(), p.unit());
            h = toPx(p.height(), p.unit());
        } else if (a.has("width") || a.has("height") || a.has("aspect")) {
            String unit = a.has("unit") ? a.str("unit") : "in";
            if (a.has("width")) w = toPx(a.number("width"), unit);
            if (a.has("height")) h = toPx(a.number("height"), unit);
            if (a.has("aspect")) {
                double ratio = ASPECTS.get(a.str("aspect"));
                if (a.has("height") && !a.has("width")) w = h * ratio; else h = w / ratio;
            }
        }
        if (!sized && !a.has("backgroundColor")) {
            throw new McpToolException("Give a preset, or a width and/or height (with unit), or an aspect, or a backgroundColor.");
        }
        if (w < MIN_CANVAS_PX || h < MIN_CANVAS_PX || w > MAX_CANVAS_PX || h > MAX_CANVAS_PX) {
            throw new McpToolException("The poster must be between " + (int) MIN_CANVAS_PX + " and " + (int) MAX_CANVAS_PX + " px on each side ("
                    + round2(w / PX_PER_INCH) + " x " + round2(h / PX_PER_INCH) + " in is outside that; 96 px = 1 in).");
        }
        if (sized) {
            doc.put("width", round2(w));
            doc.put("height", round2(h));
        }
        if (a.has("backgroundColor")) doc.put("colour", colour(a.str("backgroundColor")));
        Map<String, Object> out = new LinkedHashMap<>(canvasSummary(doc));
        out.put("backgroundColor", doc.path("colour").asText("#FFFFFF"));
        if (sized) out.put("note", "Font sizes, padding and gaps are in pixels and do not scale with the canvas: re-check type size with render_poster and update_nodes.");
        return out;
    }

    /** The canvas bar's background image: a stored picture URL, or null to clear it. */
    public void setBackgroundImage(ObjectNode doc, String url) {
        if (url == null) doc.remove("backgroundImage"); else doc.put("backgroundImage", url);
    }

    // ---- layout resizing (drag the dividers) ----------------------------------------------------------------------

    private static final double EPS = 0.001;
    /** MIN_PANEL_WIDTH_PX / MIN_PANEL_HEIGHT_PX in layoutEngine.ts. */
    private static final double MIN_PANEL_WIDTH_PX = 80;
    private static final double MIN_PANEL_HEIGHT_PX = 60;

    /**
     * Moves one divider between sections, as dragging a resize handle does (computeResizeHandles + applyHandleResize in
     * layoutEngine.ts). {@code edge} is the side of {@code sectionId} that moves; the sections on the other side of that divider
     * give or take the space. Either {@code toPct} (make the section this % of the poster's width/height) or {@code deltaPct}
     * (grow it by this % of the poster; negative shrinks).
     */
    public Map<String, Object> resizeSections(ObjectNode doc, String sectionId, String edge, Double toPct, Double deltaPct) {
        ObjectNode nodes = nodesOf(doc);
        Map<String, LayoutNode> ls = layoutOf(doc.get("layoutState"));
        LayoutNode me = ls.get(sectionId);
        if (me == null) throw new McpToolException("sectionId must be a top-level section or the title banner (see list_nodes).");
        boolean vertical = edge.equals("left") || edge.equals("right");
        boolean meIsA = edge.equals("right") || edge.equals("bottom");

        double minPos = Double.MAX_VALUE, maxPos = -Double.MAX_VALUE;
        for (LayoutNode n : ls.values()) {
            minPos = Math.min(minPos, vertical ? n.getCol() : n.getRow());
            maxPos = Math.max(maxPos, vertical ? n.getCol() + n.getColSpan() : n.getRow() + n.getRowSpan());
        }
        double line = vertical ? (meIsA ? me.getCol() + me.getColSpan() : me.getCol()) : (meIsA ? me.getRow() + me.getRowSpan() : me.getRow());
        if (line <= minPos + EPS || line >= maxPos - EPS) {
            throw new McpToolException("The " + edge + " edge of that section is the poster's outer border: nothing is beyond it to trade space with. "
                    + "Resize the edge that faces another section (or resize the neighbour's edge towards it).");
        }

        // the panels on each side of the divider that move together (one resize handle in the editor)
        List<LayoutNode> candA = new ArrayList<>();
        List<LayoutNode> candB = new ArrayList<>();
        for (LayoutNode n : ls.values()) {
            double end = vertical ? n.getCol() + n.getColSpan() : n.getRow() + n.getRowSpan();
            double start = vertical ? n.getCol() : n.getRow();
            if (Math.abs(end - line) < EPS) candA.add(n);
            if (Math.abs(start - line) < EPS) candB.add(n);
        }
        java.util.Set<String> sideA = new java.util.LinkedHashSet<>();
        java.util.Set<String> sideB = new java.util.LinkedHashSet<>();
        (meIsA ? sideA : sideB).add(sectionId);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (LayoutNode b : candB) {
                if (!sideB.contains(b.getId()) && overlapsAny(b, candA, sideA, vertical)) { sideB.add(b.getId()); changed = true; }
            }
            for (LayoutNode a2 : candA) {
                if (!sideA.contains(a2.getId()) && overlapsAny(a2, candB, sideB, vertical)) { sideA.add(a2.getId()); changed = true; }
            }
        }
        if (sideA.isEmpty() || sideB.isEmpty()) throw new McpToolException("No section faces that edge, so there is nothing to resize against.");

        double total = maxPos - minPos;
        double current = vertical ? me.getColSpan() : me.getRowSpan();
        double wantGrow = toPct != null ? toPct / 100.0 * total - current : deltaPct / 100.0 * total;
        double delta = meIsA ? wantGrow : -wantGrow;   // + = side A (left/top) grows
        if (Math.abs(delta) < EPS) throw new McpToolException("That section is already that size.");

        double gap = doc.path("settings").path("gap").asDouble(72);
        double canvasW = doc.path("width").asDouble(DEFAULT_WIDTH);
        double canvasH = doc.path("height").asDouble(DEFAULT_HEIGHT);
        int numCols = Math.max(1, doc.path("numCols").asInt(1));
        int numRows = Math.max(1, doc.path("numRows").asInt(1));
        double colW = Math.max(1, (canvasW - 2 * gap - (numCols - 1) * gap) / numCols);
        double rowH = Math.max(1, (canvasH - 2 * gap - (numRows - 1) * gap) / numRows);
        double unit = vertical ? colW : rowH;
        double minSpan = Math.max(0.1, (vertical ? MIN_PANEL_WIDTH_PX : MIN_PANEL_HEIGHT_PX) / unit);

        // clamp exactly as applyHandleResize does
        double maxGrowA = Double.MAX_VALUE, maxShrinkA = Double.MAX_VALUE, maxShrinkByPos = Double.MAX_VALUE, maxGrowByBound = Double.MAX_VALUE;
        for (String id : sideB) {
            LayoutNode n = ls.get(id);
            maxGrowA = Math.min(maxGrowA, (vertical ? n.getColSpan() : n.getRowSpan()) - minSpan);
            maxShrinkByPos = Math.min(maxShrinkByPos, vertical ? n.getCol() : n.getRow());
        }
        for (String id : sideA) {
            LayoutNode n = ls.get(id);
            maxShrinkA = Math.min(maxShrinkA, (vertical ? n.getColSpan() : n.getRowSpan()) - minSpan);
            maxGrowByBound = Math.min(maxGrowByBound, maxPos - (vertical ? n.getCol() + n.getColSpan() : n.getRow() + n.getRowSpan()));
        }
        double clamped = delta >= 0
                ? Math.max(0, Math.min(Math.min(maxGrowA, maxGrowByBound), delta))
                : -Math.max(0, Math.min(Math.min(maxShrinkA, maxShrinkByPos), -delta));
        if (Math.abs(clamped) < EPS) {
            throw new McpToolException("That edge can't move that way: a neighbouring section would become smaller than the minimum (" + (int) MIN_PANEL_WIDTH_PX
                    + " px wide / " + (int) MIN_PANEL_HEIGHT_PX + " px high). Check list_nodes for the current sizes.");
        }
        for (String id : sideA) {
            LayoutNode n = ls.get(id);
            if (vertical) n.setColSpan(round(n.getColSpan() + clamped)); else n.setRowSpan(round(n.getRowSpan() + clamped));
        }
        for (String id : sideB) {
            LayoutNode n = ls.get(id);
            if (vertical) { n.setCol(round(n.getCol() + clamped)); n.setColSpan(round(n.getColSpan() - clamped)); }
            else { n.setRow(round(n.getRow() + clamped)); n.setRowSpan(round(n.getRowSpan() - clamped)); }
        }
        doc.set("layoutState", mapper.valueToTree(ls));

        double minCol = Double.MAX_VALUE, maxCol = -Double.MAX_VALUE, minRow = Double.MAX_VALUE, maxRow = -Double.MAX_VALUE;
        for (LayoutNode n : ls.values()) {
            minCol = Math.min(minCol, n.getCol());
            maxCol = Math.max(maxCol, n.getCol() + n.getColSpan());
            minRow = Math.min(minRow, n.getRow());
            maxRow = Math.max(maxRow, n.getRow() + n.getRowSpan());
        }
        List<Map<String, Object>> affected = new ArrayList<>();
        java.util.Set<String> all = new java.util.LinkedHashSet<>(sideA);
        all.addAll(sideB);
        for (String id : all) {
            LayoutNode n = ls.get(id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("sectionId", id);
            m.put("name", sectionName(nodes, id));
            m.put("widthPct", round2(n.getColSpan() / (maxCol - minCol) * 100));
            m.put("heightPct", round2(n.getRowSpan() / (maxRow - minRow) * 100));
            affected.add(m);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("moved", edge + " edge of " + sectionName(nodes, sectionId));
        if (Math.abs(clamped - delta) > EPS) out.put("limited", "stopped early: a neighbouring section reached its minimum size");
        out.put("sections", affected);
        return out;
    }

    private static boolean overlapsAny(LayoutNode n, List<LayoutNode> others, java.util.Set<String> members, boolean vertical) {
        for (LayoutNode o : others) {
            if (!members.contains(o.getId())) continue;
            double a0 = vertical ? n.getRow() : n.getCol();
            double a1 = a0 + (vertical ? n.getRowSpan() : n.getColSpan());
            double b0 = vertical ? o.getRow() : o.getCol();
            double b1 = b0 + (vertical ? o.getRowSpan() : o.getColSpan());
            if (a0 < b1 && b0 < a1) return true;
        }
        return false;
    }

    private static String sectionName(ObjectNode nodes, String id) {
        JsonNode sec = nodes.path(id);
        if ("title".equals(sec.path("subType").asText())) return "title banner";
        for (JsonNode c : sec.path("children")) {
            JsonNode child = nodes.path(c.asText());
            if ("header".equals(child.path("subType").asText())) return "\"" + child.path("properties").path("text").asText("") + "\"";
        }
        return id;
    }

    /**
     * Sets how a section's height is shared between its blocks (the editor's RESIZE_CONTENT_LAYOUT drag). Blocks share the height
     * equally when added; give every block a relative {@code weight} to change that (2 : 1 = two thirds : one third).
     */
    public Map<String, Object> resizeBlocks(ObjectNode doc, String sectionId, List<ToolArgs> items) {
        ObjectNode nodes = nodesOf(doc);
        if (!(nodes.get(sectionId) instanceof ObjectNode section) || !List.of("section", "title").contains(section.path("subType").asText())) {
            throw new McpToolException("sectionId must be a section or the title banner (see list_nodes).");
        }
        ObjectNode props = section.withObjectProperty("properties");
        Map<String, LayoutNode> cl = layoutOf(props.get("contentLayoutState"));
        if (cl.isEmpty()) throw new McpToolException("That section has no blocks to resize.");
        Map<String, Double> weights = new LinkedHashMap<>();
        for (ToolArgs item : items) {
            String id = item.str("nodeId");
            if (!cl.containsKey(id)) throw new McpToolException("'" + id + "' is not a block of that section (blocks: " + String.join(", ", cl.keySet()) + ").");
            if (weights.put(id, item.number("weight")) != null) throw new McpToolException("Block '" + id + "' is listed twice.");
        }
        for (String id : cl.keySet()) {
            if (!weights.containsKey(id)) throw new McpToolException("Give a weight for every block of the section; missing '" + id + "' (blocks: " + String.join(", ", cl.keySet()) + ").");
        }
        List<LayoutNode> stack = new ArrayList<>(cl.values());
        stack.sort(java.util.Comparator.comparingDouble(LayoutNode::getRow));
        LayoutNode first = stack.get(0);
        for (LayoutNode n : stack) {
            if (Math.abs(n.getCol() - first.getCol()) > EPS || Math.abs(n.getColSpan() - first.getColSpan()) > EPS) {
                throw new McpToolException("This section's blocks are not a simple top-to-bottom stack, so their sizes can only be changed in the editor.");
            }
        }
        double totalRows = 0, sumW = 0;
        for (LayoutNode n : stack) {
            totalRows += n.getRowSpan();
            sumW += weights.get(n.getId());
        }
        double row = first.getRow();
        List<Map<String, Object>> shares = new ArrayList<>();
        for (LayoutNode n : stack) {
            double share = weights.get(n.getId()) / sumW;
            if (share < 0.04) throw new McpToolException("Every block needs at least 4% of the section: '" + n.getId() + "' would get " + round2(share * 100) + "%.");
            n.setRow(round(row));
            n.setRowSpan(round(totalRows * share));
            row += totalRows * share;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("nodeId", n.getId());
            m.put("kind", nodes.path(n.getId()).path("subType").asText());
            m.put("sharePct", round2(share * 100));
            shares.add(m);
        }
        props.set("contentLayoutState", mapper.valueToTree(cl));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sectionId", sectionId);
        out.put("blocks", shares);
        return out;
    }

    // ---- reading ----------------------------------------------------------------------------------------------------

    /** The style properties of a poster node worth showing: what the editor's side panel would display for it. */
    public static Map<String, Object> styleOf(JsonNode node) {
        JsonNode p = node.path("properties");
        String kind = node.path("subType").asText("");
        List<String> keys = switch (kind) {
            case "text", "caption", "header" -> List.of("fontFamily", "fontSize", "textColor", "fontWeight", "fontStyle", "textAlign", "verticalAlign", "lineHeight",
                    "listStyle", "textDecoration", "backgroundFill", "paddingTop", "paddingRight", "paddingBottom", "paddingLeft");
            case "section" -> List.of("fillColor", "headerColor", "headerTextColor", "headerHeight", "contentMargin", "sectionGap", "borderColor", "borderWidth", "borderEdges",
                    "headerBorderColor", "headerBorderWidth", "headerBorderEdges");
            case "title" -> List.of("fillColor", "textColor", "contentMargin", "sectionGap", "borderColor", "borderWidth", "borderEdges");
            case "imageContainer" -> List.of("fileId", "objectFit", "imageScale", "imageOffsetX", "imageOffsetY", "fillColor", "imagePxW", "imagePxH");
            default -> List.of();
        };
        Map<String, Object> out = new LinkedHashMap<>();
        for (String k : keys) {
            JsonNode v = p.get(k);
            if (v == null || v.isNull()) continue;
            if (v.isNumber()) out.put(k, v.isIntegralNumber() ? (Object) v.asLong() : (Object) round2(v.asDouble()));
            else if (v.isTextual()) out.put(k, v.asText());
            else if (v.isArray()) {
                List<String> items = new ArrayList<>();
                for (JsonNode i : v) items.add(i.asText());
                out.put(k, items);
            }
        }
        return out;
    }

    /** Poster-wide state for get_poster_settings: canvas, colour, background image, theme and spacing (px and inches), and what it holds. */
    public Map<String, Object> settingsOf(ObjectNode doc) {
        Map<String, Object> out = new LinkedHashMap<>(canvasSummary(doc));
        out.put("backgroundColor", doc.path("colour").asText("#FFFFFF"));
        out.put("hasBackgroundImage", doc.hasNonNull("backgroundImage") && !doc.path("backgroundImage").asText().isBlank());
        JsonNode s = doc.path("settings");
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("theme", s.path("themeName").asText(DEFAULT_THEME));
        settings.put("sectionGapIn", round2(s.path("gap").asDouble(72) / PX_PER_INCH));
        settings.put("contentMarginIn", round2(s.path("contentMargin").asDouble(24) / PX_PER_INCH));
        settings.put("headerHeightIn", round2(s.path("headerHeight").asDouble(72) / PX_PER_INCH));
        out.put("settings", settings);
        int sections = 0;
        boolean title = false;
        JsonNode nodes = doc.path("sceneGraph").path("nodes");
        for (JsonNode n : nodes) {
            String st = n.path("subType").asText("");
            if (st.equals("section")) sections++;
            if (st.equals("title")) title = true;
        }
        out.put("sections", sections);
        out.put("hasTitleBanner", title);
        out.put("gridColumns", doc.path("numCols").asInt(1));
        out.put("gridRows", doc.path("numRows").asInt(1));
        return out;
    }

    /** A top-level section's size as a share of the poster ({@code widthPct}, {@code heightPct}), from its layout cell. */
    public static Map<String, Object> shareOf(ObjectNode doc, String sectionId) {
        JsonNode ls = doc.path("layoutState");
        JsonNode cell = ls.get(sectionId);
        if (cell == null || !cell.isObject()) return null;
        double minCol = Double.MAX_VALUE, maxCol = -Double.MAX_VALUE, minRow = Double.MAX_VALUE, maxRow = -Double.MAX_VALUE;
        for (JsonNode n : ls) {
            minCol = Math.min(minCol, n.path("col").asDouble());
            maxCol = Math.max(maxCol, n.path("col").asDouble() + n.path("colSpan").asDouble());
            minRow = Math.min(minRow, n.path("row").asDouble());
            maxRow = Math.max(maxRow, n.path("row").asDouble() + n.path("rowSpan").asDouble());
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("widthPct", round2(cell.path("colSpan").asDouble() / (maxCol - minCol) * 100));
        m.put("heightPct", round2(cell.path("rowSpan").asDouble() / (maxRow - minRow) * 100));
        return m;
    }

    /** The layout cell of a top-level section ({row, col, rowSpan, colSpan}), or null. */
    public JsonNode layoutCell(ObjectNode doc, String sectionId) {
        JsonNode cell = doc.path("layoutState").get(sectionId);
        return cell != null && cell.isObject() ? cell : null;
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private Map<String, LayoutNode> layoutOf(JsonNode state) {
        if (state == null || !state.isObject()) return new LinkedHashMap<>();
        return mapper.convertValue(state, new TypeReference<LinkedHashMap<String, LayoutNode>>() { });
    }

    private static int deleteRecursively(ObjectNode nodes, String id) {
        int removed = 0;
        Deque<String> queue = new ArrayDeque<>();
        queue.add(id);
        while (!queue.isEmpty()) {
            String next = queue.poll();
            JsonNode n = nodes.get(next);
            if (n == null) continue;
            for (JsonNode c : n.path("children")) queue.add(c.asText());
            nodes.remove(next);
            removed++;
        }
        return removed;
    }

    private static void removeFrom(ArrayNode array, String id) {
        for (int i = array.size() - 1; i >= 0; i--) if (id.equals(array.get(i).asText())) array.remove(i);
    }

    private static void copyIfPresent(JsonNode from, String key, ObjectNode to) {
        if (from.has(key) && !from.get(key).isNull()) to.set(key, from.get(key));
    }

    /** getDefaultTextProperties(subType, { text }) from posterReducer.js. */
    private static ObjectNode textProperties(String subType, String text) {
        ObjectNode p = F.objectNode();
        p.put("text", text);
        p.put("fontFamily", "Roboto");
        p.put("textDecoration", "none");
        p.put("listStyle", "none");
        switch (subType) {
            case "header" -> {
                p.put("fontSize", 48);
                p.put("fontWeight", "bold");
                p.put("textColor", "#FFFFFF");
                p.put("textAlign", "center");
                p.put("verticalAlign", "middle");
                p.put("lineHeight", 1);
            }
            case "caption" -> {
                p.put("fontSize", 24);
                p.put("fontWeight", "bold");
                p.put("textColor", "#000000");
                p.put("textAlign", "left");
                p.put("verticalAlign", "top");
                p.put("lineHeight", 1);
                p.put("fill", "transparent");
            }
            default -> {
                p.put("fontSize", 30);
                p.put("fontWeight", "bold");
                p.put("textColor", "#000000");
                p.put("textAlign", "justify");
                p.put("verticalAlign", "top");
                p.put("lineHeight", 1.15);
                p.put("fill", "transparent");
            }
        }
        return p;
    }

    private static ObjectNode simpleTransform() {
        ObjectNode t = F.objectNode();
        t.put("x", 0);
        t.put("y", 0);
        return t;
    }

    private static ObjectNode transform() {
        ObjectNode t = F.objectNode();
        t.put("x", 0).put("y", 0).put("rotation", 0).put("scaleX", 1).put("scaleY", 1).put("skewX", 0).put("skewY", 0);
        return t;
    }

    private static String suffix() {
        String alphabet = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder(5);
        for (int i = 0; i < 5; i++) sb.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        return sb.toString();
    }

    private static String now() {
        return Instant.now().toString();
    }
}
