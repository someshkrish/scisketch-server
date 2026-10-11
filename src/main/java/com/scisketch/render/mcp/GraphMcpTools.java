package com.scisketch.render.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.controller.v1.DatasetController;
import com.scisketch.render.controller.v1.GraphController;
import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.Graph;
import com.scisketch.render.modal.GraphConfig;
import com.scisketch.render.modal.GraphStyleOverride;
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.GraphConfigRepository;
import com.scisketch.render.repository.GraphRepository;
import com.scisketch.render.repository.GraphStyleOverrideRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;
import static com.scisketch.render.mcp.McpBounds.text;
import static com.scisketch.render.mcp.McpBounds.value;

/**
 * Create and edit graphs. A graph is a record (chart type + which dataset columns go where + filters); the
 * chart image is produced by the SciSketch editor when the graph is opened and saved, so changes made here
 * show up in the editor immediately but the stored preview image is refreshed there. Both tools verify the
 * user can EDIT the sketch the dataset belongs to and that every named column really exists in the dataset.
 */
@Component
public class GraphMcpTools implements McpToolProvider {
    /** The chart types the editor's graph creator offers (GraphCreatorPanel CHART_TYPES). */
    static final String[] CHART_TYPES = {"column", "barh", "box", "violin", "mean_point", "mean_line", "scatter",
            "doseresponse", "line", "pie", "donut", "heatmap", "well_plate"};
    static final int MAX_GRAPHS_PER_DATASET = 100;

    /**
     * Which columns each chart type needs before the graph editor can render and save it (the editor disables
     * "Continue" otherwise). Verified against the editor: box/violin need an x variable (the groups) as well as a
     * y; pie/donut use category + value; heatmap/well_plate use x, y and a value column.
     */
    static String missingMapping(String type, String xAxis, List<String> yAxes, String category, String value) {
        boolean x = xAxis != null && !xAxis.isBlank();
        boolean y = yAxes != null && !yAxes.isEmpty();
        boolean cat = category != null && !category.isBlank();
        boolean val = value != null && !value.isBlank();
        List<String> missing = new ArrayList<>();
        switch (type) {
            case "pie", "donut" -> {
                if (!cat) missing.add("category (the column of slice names)");
                if (!val) missing.add("value (the numeric column)");
            }
            case "heatmap", "well_plate" -> {
                if (!x) missing.add("xAxis (e.g. the plate column)");
                if (!y) missing.add("yAxes (one column, e.g. the plate row)");
                if (!val) missing.add("value (the measured column)");
            }
            case "box", "violin" -> {
                if (!x) missing.add("xAxis (the column that defines the groups along the x axis)");
                if (!y) missing.add("yAxes (the measured column)");
            }
            default -> {
                if (!x) missing.add("xAxis");
                if (!y) missing.add("yAxes");
            }
        }
        return missing.isEmpty() ? null : "A '" + type + "' graph also needs: " + String.join(", ", missing) + ".";
    }

    private static void requireMapping(String type, String xAxis, List<String> yAxes, String category, String value) {
        String problem = missingMapping(type, xAxis, yAxes, category, value);
        if (problem != null) throw new McpToolException(problem + " (see get_dataset_columns for the column names.)");
    }

    private final ObjectMapper mapper;
    private final AccessControlService access;
    private final DatasetRepository datasets;
    private final GraphRepository graphRepository;
    private final GraphConfigRepository graphConfigs;
    private final DatasetController datasetController;
    private final GraphController graphController;
    private final TransactionTemplate tx;
    private final RenderMcpTools renders;
    private final GraphStyleOverrideRepository styleRepository;

    public GraphMcpTools(ObjectMapper mapper, AccessControlService access, DatasetRepository datasets,
            GraphRepository graphRepository, GraphConfigRepository graphConfigs,
            DatasetController datasetController, GraphController graphController, TransactionTemplate tx, RenderMcpTools renders,
            GraphStyleOverrideRepository styleRepository) {
        this.styleRepository = styleRepository;
        this.mapper = mapper;
        this.renders = renders;
        this.access = access;
        this.datasets = datasets;
        this.graphRepository = graphRepository;
        this.graphConfigs = graphConfigs;
        this.datasetController = datasetController;
        this.graphController = graphController;
        this.tx = tx;
    }

    private static final List<ToolArg> CONFIG_ARGS = List.of(
            ToolArg.string("xAxis", "Column for the x axis / categories", 255),
            ToolArg.stringList("yAxes", "Column(s) for the y axis (up to 10)", 10, 255),
            ToolArg.string("grouping", "Column to group/colour by", 255),
            ToolArg.string("category", "Category column (pie/donut)", 255),
            ToolArg.string("value", "Value column (pie/donut/heatmap)", 255),
            ToolArg.enumOf("dataLayout", "Is the data in long or wide layout", null, "long", "wide"));

    /** The legend placements the editor's Legend panel offers (the chart service's apply_legend understands each). */
    static final String[] LEGEND_POSITIONS = {"none", "best",
            "inside_top_left", "inside_top_center", "inside_top_right", "inside_center_left", "inside_center", "inside_center_right",
            "inside_bottom_left", "inside_bottom_center", "inside_bottom_right",
            "outside_top_left", "outside_top_center", "outside_top_right", "outside_center_left", "outside_center_right",
            "outside_bottom_left", "outside_bottom_center", "outside_bottom_right"};

    private static final java.util.regex.Pattern HEX = java.util.regex.Pattern.compile("^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$");

    /**
     * Look-and-feel settings, the ones the graph editor's side panel has. Limits are the editor's own slider ranges. Axis titles default
     * to the column names and the chart title to the graph name; sizes are the chart's own points (a chart is drawn about 9 in wide, then
     * scaled to wherever it is placed, so a figure on a big poster needs larger text than the defaults of 14 / 12 / 10).
     */
    private static final List<ToolArg> STYLE_ARGS = List.of(
            // Text & Labels
            ToolArg.string("title", "Chart title shown on the chart (default: the graph name)", 255),
            ToolArg.string("xLabel", "Title of the x / category axis (default: the xAxis column name)", 255),
            ToolArg.string("yLabel", "Title of the y / value axis (default: the y column name)", 255),
            ToolArg.string("categoryLabel", "Pie / donut only: the category label (stored like the editor does; the chart itself has no axes to draw it on)", 255),
            ToolArg.string("valueLabel", "Pie / donut only: the value label (stored like the editor does; the chart itself has no axes to draw it on)", 255),
            // Fonts Style
            ToolArg.enumOf("fontFamily", "Chart text font: the default sans-serif is an Arial-compatible face (what journals ask for); pick Roboto or Helvetica to match a poster's text",
                    null, "sans-serif", "Helvetica", "Roboto", "serif", "monospace", "Source Code Pro", "DejaVu Sans"),
            ToolArg.enumOf("fontStyle", "Chart text style: normal or italic (all chart text)", null, "normal", "italic"),
            ToolArg.color("textColor", "Colour of all chart text (default #222222)"),
            ToolArg.optionalInteger("titleFontSize", "Chart title size in pt, 8-24 (default 14)", 8, 24),
            ToolArg.enumOf("titleFontWeight", "Chart title weight (default bold)", null, "normal", "bold"),
            ToolArg.optionalInteger("axisFontSize", "Axis title size in pt, 7-20 (default 12)", 7, 20),
            ToolArg.enumOf("axisFontWeight", "Axis title weight (default normal)", null, "normal", "bold"),
            ToolArg.optionalInteger("tickFontSize", "Tick label size in pt, 6-18 (default 10)", 6, 18),
            // Color Palette
            ToolArg.enumOf("palette", "One of the editor's colour palettes (series / bars take its colours in order; mono_* are one-hue dark-to-light ramps). The chart gets as many "
                    + "distinct colours as it has series, generated from the palette when it lists fewer", null, GraphPalettes.ids()),
            ToolArg.stringList("colors", "Your own series colours as hex (#RRGGBB), up to 12, in order: for brand or institution colours. Overrides palette. A chart with more "
                    + "series than colours gets extra colours generated between them", 12, 9),
            ToolArg.color("barColor", "Column / bar charts with one series: draw ALL bars in this one colour (a palette of one colour; wins over palette and colors)"),
            // Legend
            ToolArg.enumOf("legendPosition", "Where the legend goes: none hides it; best lets the chart pick (default; none for pie/donut); inside_<top|center|bottom>_<left|center|right> "
                    + "places it over the plot; outside_<top|center|bottom>_<left|center|right> places it beside the plot (the editor's 3x3 grids)", null, LEGEND_POSITIONS),
            // Background & Grid
            ToolArg.string("bgColor", "Chart background: 'transparent' (default, so the chart sits on whatever it is placed on) or a hex colour such as #FFFFFF", 11),
            ToolArg.enumOf("grid", "Gridlines: show (default) or hide", null, "show", "hide"),
            ToolArg.color("gridColor", "Gridline colour (default #DDDDDD)"));

    /** Names of the look-and-feel arguments create_graph / update_graph take (the guide must document every one: GraphGuideMcpToolsTest). */
    static List<String> styleArgNames() {
        return STYLE_ARGS.stream().map(ToolArg::name).toList();
    }

    /**
     * Folds style arguments into a style map shaped like the editor's {@code styleOverrides} (camelCase keys, {@code colors} as a list).
     * Only the fields given change. Colour precedence: barColor, then colors, then palette. Returns whether anything was given.
     */
    static boolean applyStyle(Map<String, Object> style, ToolArgs a) {
        boolean any = false;
        for (String k : new String[] {"title", "xLabel", "yLabel", "categoryLabel", "valueLabel"}) {
            if (a.has(k)) { style.put(k, a.str(k).isBlank() ? null : a.str(k)); any = true; }
        }
        for (String k : new String[] {"fontFamily", "fontStyle", "textColor", "titleFontWeight", "axisFontWeight", "legendPosition", "gridColor"}) {
            if (a.has(k)) { style.put(k, a.str(k)); any = true; }
        }
        for (String k : new String[] {"titleFontSize", "axisFontSize", "tickFontSize"}) {
            if (a.has(k)) { style.put(k, a.integer(k)); any = true; }
        }
        if (a.has("bgColor")) {
            String bg = a.str("bgColor").trim();
            if (!bg.equalsIgnoreCase("transparent") && !HEX.matcher(bg).matches()) {
                throw new McpToolException("'bgColor' must be 'transparent' or a hex colour like #FFFFFF.");
            }
            style.put("bgColor", bg.equalsIgnoreCase("transparent") ? "transparent" : bg);
            any = true;
        }
        if (a.has("grid")) { style.put("showGrid", a.str("grid").equals("show")); any = true; }
        if (a.has("palette")) {
            style.put("selectedPalette", a.str("palette"));
            style.put("colors", new ArrayList<>(GraphPalettes.BY_ID.get(a.str("palette"))));
            any = true;
        }
        if (a.has("colors")) {
            List<String> own = a.strings("colors");
            if (own.isEmpty()) throw new McpToolException("'colors' needs at least one hex colour (or leave it out).");
            for (String c : own) {
                if (!HEX.matcher(c).matches()) throw new McpToolException("'colors' must be hex colours like #1A3A8F (got '" + c + "').");
            }
            style.put("colors", new ArrayList<>(own));
            any = true;
        }
        if (a.has("barColor")) {
            style.put("colors", new ArrayList<>(List.of(a.str("barColor"))));
            any = true;
        }
        return any;
    }

    @Override
    public List<McpTool> tools() {
        List<ToolArg> createArgs = new ArrayList<>(List.of(
                ToolArg.id("datasetId", "The dataset to chart (from list_datasets)", true),
                ToolArg.requiredString("name", "Graph name (1-120 characters)", 120),
                ToolArg.requiredEnum("chartType", "Chart type", CHART_TYPES)));
        createArgs.addAll(CONFIG_ARGS);
        createArgs.addAll(STYLE_ARGS);

        List<ToolArg> updateArgs = new ArrayList<>(List.of(
                ToolArg.id("graphId", "The graph to change (from list_graphs)", true),
                ToolArg.string("name", "New name", 120),
                ToolArg.enumOf("chartType", "New chart type", null, CHART_TYPES)));
        updateArgs.addAll(CONFIG_ARGS);
        updateArgs.addAll(STYLE_ARGS);
        updateArgs.add(ToolArg.objectList("filters", "Replace the filters: only rows whose column is one of selectedValues are used. "
                        + "Pass an empty list to remove all filters.", 0, 10,
                List.of(ToolArg.requiredString("column", "Column to filter on", 255),
                        ToolArg.stringList("selectedValues", "Values to keep (up to 200)", 200, 255))));

        return List.of(
                McpTool.write("create_graph", "Create a graph from a dataset",
                        "Create a graph on one of your datasets: pick the chart type and which columns map to x / y / grouping. Column names are checked "
                                + "against the dataset (see get_dataset_columns). The graph appears in the sketch immediately; its preview image is "
                                + "drawn and stored right away (the result's previewImage says whether that worked). Sub-datasets/filters are not created here. Every setting of the editor's style panel is an argument here (text and labels, fonts, palette, legend, background and grid); call get_graph_guide first. For a figure that will sit on a poster raise the text sizes (e.g. tickFontSize 16-18, axisFontSize 18-20, titleFontSize 22-24) and give a one-series column / barh chart a single barColor.",
                        "graph:write", false, createArgs, (caller, a) -> withPreview(caller.userId(), tx.execute(status -> createGraph(caller.userId(), a)))),

                McpTool.write("update_graph", "Edit a graph",
                        "Change a graph's name, chart type, column mapping, filters or look (any setting of the editor's style panel: text and labels, fonts, palette, legend, background, grid). Only the fields you pass change; pass an empty string to clear a "
                                + "column field. Column names are checked against the dataset. The preview image is redrawn and stored right away "
                                + "(the result's previewImage says whether that worked).",
                        "graph:write", true, updateArgs, (caller, a) -> withPreview(caller.userId(), updateGraph(caller.userId(), a))));
    }

    // ---- create ----------------------------------------------------------------------------------

    /** Runs inside a transaction (see the tool registration): the graph and its config are created together or not at all. */
    Object createGraph(String userId, ToolArgs a) {
        Dataset dataset = datasets.findById(a.str("datasetId"))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found"));
        requireEdit(dataset, userId);
        Set<String> columns = columnNames(userId, dataset.getId());
        validateColumns(columns, a);
        requireMapping(a.str("chartType"), a.str("xAxis"), a.has("yAxes") ? a.strings("yAxes") : List.of(),
                a.str("category"), a.str("value"));
        if (graphRepository.findByDatasetId(dataset.getId()).size() >= MAX_GRAPHS_PER_DATASET) {
            throw new McpToolException("This dataset already has " + MAX_GRAPHS_PER_DATASET + " graphs.");
        }

        Graph graph = new Graph();
        graph.setDataset(dataset);
        graph.setOrg(dataset.getOrg());
        graph.setName(a.str("name").trim());
        graph.setType(a.str("chartType"));
        graph = graphRepository.save(graph);

        GraphConfig config = new GraphConfig();
        config.setGraph(graph);
        config.setxAxis(blankToNull(a.str("xAxis")));
        config.setyAxes(json(a.has("yAxes") ? a.strings("yAxes") : List.of()));
        config.setGrouping(blankToNull(a.str("grouping")));
        config.setCategory(blankToNull(a.str("category")));
        config.setValue(blankToNull(a.str("value")));
        config.setDataLayout(a.has("dataLayout") ? a.str("dataLayout") : "long");
        config = graphConfigs.save(config);
        graph.setConfig(config);
        Map<String, Object> style = new LinkedHashMap<>();
        if (applyStyle(style, a)) saveStyle(config, style);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("id", graph.getId());
        out.put("name", graph.getName());
        out.put("chartType", graph.getType());
        out.put("datasetId", dataset.getId());
        out.put("sketchId", dataset.getProjectId());
        out.put("previewImage", "pending");
        return out;
    }

    // ---- update ----------------------------------------------------------------------------------

    Object updateGraph(String userId, ToolArgs a) {
        // Read the current state through the controller (applies VIEW checks) so unspecified fields keep their value:
        // the controller's update overwrites every config field it is given, including with null.
        JsonNode ctx = McpSupport.body(mapper, graphController.getEditContext(userId, a.str("graphId")));
        JsonNode cur = ctx.path("graph");
        JsonNode curCfg = ctx.path("config");
        String datasetId = cur.path("dataset_id").asText(null);
        if (datasetId == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found");

        Set<String> columns = columnNames(userId, datasetId);
        validateColumns(columns, a);
        List<Map<String, Object>> filters = null;
        if (a.has("filters")) {
            filters = new ArrayList<>();
            for (ToolArgs f : a.list("filters")) {
                if (!columns.contains(f.str("column"))) throw unknownColumn(f.str("column"), columns);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("column", f.str("column"));
                m.put("selectedValues", f.strings("selectedValues") == null ? List.of() : f.strings("selectedValues"));
                filters.add(m);
            }
        }

        Map<String, Object> body = new LinkedHashMap<>();
        if (a.has("name")) body.put("name", a.str("name").trim());
        if (a.has("chartType")) body.put("type", a.str("chartType"));

        List<String> curY = new ArrayList<>();
        curCfg.path("y_axes").forEach(y -> curY.add(y.asText()));
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("xAxis", a.has("xAxis") ? blankToNull(a.str("xAxis")) : value(curCfg, "x_axis"));
        config.put("yAxes", a.has("yAxes") ? a.strings("yAxes") : curY);
        config.put("grouping", a.has("grouping") ? blankToNull(a.str("grouping")) : value(curCfg, "grouping"));
        config.put("category", a.has("category") ? blankToNull(a.str("category")) : value(curCfg, "category"));
        config.put("value", a.has("value") ? blankToNull(a.str("value")) : value(curCfg, "value"));
        config.put("dataLayout", a.has("dataLayout") ? a.str("dataLayout") : value(curCfg, "data_layout"));
        body.put("config", config);
        if (filters != null) body.put("filters", filters);
        // The controller overwrites every style field it is sent, so start from what the graph has now and change only what was given.
        Map<String, Object> style = new LinkedHashMap<>();
        JsonNode curStyle = curCfg.path("style_overrides");
        if (curStyle.isObject()) style.putAll(mapper.convertValue(curStyle, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() { }));
        boolean styled = applyStyle(style, a);
        if (styled) body.put("styleOverrides", style);

        // Check the RESULT of the merge, but only when this edit touches the chart type or the column mapping, so a
        // rename never trips over a graph that was already incomplete.
        if (a.has("chartType") || a.has("xAxis") || a.has("yAxes") || a.has("category") || a.has("value")) {
            String finalType = a.has("chartType") ? a.str("chartType") : cur.path("type").asText();
            @SuppressWarnings("unchecked") List<String> finalY = (List<String>) config.get("yAxes");
            requireMapping(finalType, (String) config.get("xAxis"), finalY, (String) config.get("category"), (String) config.get("value"));
        }

        JsonNode updated = McpSupport.body(mapper, graphController.updateGraph(userId, a.str("graphId"), body));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("id", value(updated, "id"));
        out.put("name", text(updated, "name", 120));
        out.put("chartType", value(updated, "type"));
        out.put("config", config);
        out.put("filtersReplaced", filters != null);
        if (styled) out.put("styleChanged", true);
        out.put("previewImage", "pending");
        return out;
    }

    /** Creates the graph's style row from a style map (the same fields the controller stores; widths are the column widths). */
    private void saveStyle(GraphConfig config, Map<String, Object> style) {
        GraphStyleOverride so = new GraphStyleOverride();
        so.setGraphConfig(config);
        so.setTitle(clip((String) style.get("title"), 255));
        so.setxLabel(clip((String) style.get("xLabel"), 255));
        so.setyLabel(clip((String) style.get("yLabel"), 255));
        so.setCategoryLabel(clip((String) style.get("categoryLabel"), 255));
        so.setValueLabel(clip((String) style.get("valueLabel"), 255));
        so.setTitleFontSize((Integer) style.get("titleFontSize"));
        so.setTitleFontWeight((String) style.get("titleFontWeight"));
        so.setAxisFontSize((Integer) style.get("axisFontSize"));
        so.setAxisFontWeight((String) style.get("axisFontWeight"));
        so.setTickFontSize((Integer) style.get("tickFontSize"));
        so.setSelectedPalette((String) style.get("selectedPalette"));
        so.setFontFamily((String) style.get("fontFamily"));
        so.setFontStyle((String) style.get("fontStyle"));
        so.setTextColor((String) style.get("textColor"));
        so.setLegendPosition((String) style.get("legendPosition"));
        so.setBgColor((String) style.get("bgColor"));
        so.setGridColor((String) style.get("gridColor"));
        so.setShowGrid((Boolean) style.get("showGrid"));
        if (style.get("colors") != null) {
            try {
                so.setColors(mapper.writeValueAsString(style.get("colors")));
            } catch (JsonProcessingException e) {
                throw new McpToolException("Could not encode the colours.");
            }
        }
        styleRepository.save(so);
        config.setStyleOverride(so);
    }

    private static String clip(String s, int max) {
        return s != null && s.length() > max ? s.substring(0, max) : s;
    }

    // ---- shared ----------------------------------------------------------------------------------

    /** After the graph change has been committed, draws and stores its preview picture (best effort) and reports what happened. */
    @SuppressWarnings("unchecked")
    private Object withPreview(String userId, Object result) {
        if (result instanceof Map<?, ?> m && m.get("id") instanceof String graphId) {
            ((Map<String, Object>) m).put("previewImage", renders.tryStorePreview(userId, graphId));
        }
        return result;
    }

    private void requireEdit(Dataset dataset, String userId) {
        String projectId = dataset.getProjectId();
        if (projectId == null || projectId.isBlank()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");
        access.requireAccess(ResourceType.SKETCH, projectId, userId, AccessLevel.EDIT);
    }

    private Set<String> columnNames(String userId, String datasetId) {
        Set<String> names = new HashSet<>();
        McpSupport.body(mapper, datasetController.getColumnsMetadata(userId, datasetId))
                .forEach(c -> names.add(c.path("name").asText()));
        return names;
    }

    private void validateColumns(Set<String> columns, ToolArgs a) {
        List<String> referenced = new ArrayList<>();
        for (String k : new String[] {"xAxis", "grouping", "category", "value"}) {
            if (a.has(k) && !a.str(k).isBlank()) referenced.add(a.str(k));
        }
        if (a.has("yAxes")) referenced.addAll(a.strings("yAxes"));
        for (String c : referenced) {
            if (!columns.contains(c)) throw unknownColumn(c, columns);
        }
    }

    private static McpToolException unknownColumn(String column, Set<String> columns) {
        List<String> shown = columns.stream().sorted().limit(40).toList();
        return new McpToolException("Column '" + column + "' does not exist in this dataset. Available columns: " + shown + ".");
    }

    private String json(List<String> list) {
        try {
            return mapper.writeValueAsString(list);
        } catch (JsonProcessingException e) {
            throw new McpToolException("Could not encode the column list.");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
