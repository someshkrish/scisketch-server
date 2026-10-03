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
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.GraphConfigRepository;
import com.scisketch.render.repository.GraphRepository;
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
    static final String[] CHART_TYPES = {"column", "box", "violin", "mean_point", "mean_line", "scatter",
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

    public GraphMcpTools(ObjectMapper mapper, AccessControlService access, DatasetRepository datasets,
            GraphRepository graphRepository, GraphConfigRepository graphConfigs,
            DatasetController datasetController, GraphController graphController, TransactionTemplate tx, RenderMcpTools renders) {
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

    @Override
    public List<McpTool> tools() {
        List<ToolArg> createArgs = new ArrayList<>(List.of(
                ToolArg.id("datasetId", "The dataset to chart (from list_datasets)", true),
                ToolArg.requiredString("name", "Graph name (1-120 characters)", 120),
                ToolArg.requiredEnum("chartType", "Chart type", CHART_TYPES)));
        createArgs.addAll(CONFIG_ARGS);

        List<ToolArg> updateArgs = new ArrayList<>(List.of(
                ToolArg.id("graphId", "The graph to change (from list_graphs)", true),
                ToolArg.string("name", "New name", 120),
                ToolArg.enumOf("chartType", "New chart type", null, CHART_TYPES)));
        updateArgs.addAll(CONFIG_ARGS);
        updateArgs.add(ToolArg.objectList("filters", "Replace the filters: only rows whose column is one of selectedValues are used. "
                        + "Pass an empty list to remove all filters.", 0, 10,
                List.of(ToolArg.requiredString("column", "Column to filter on", 255),
                        ToolArg.stringList("selectedValues", "Values to keep (up to 200)", 200, 255))));

        return List.of(
                McpTool.write("create_graph", "Create a graph from a dataset",
                        "Create a graph on one of your datasets: pick the chart type and which columns map to x / y / grouping. Column names are checked "
                                + "against the dataset (see get_dataset_columns). The graph appears in the sketch immediately; its preview image is "
                                + "drawn and stored right away (the result's previewImage says whether that worked). Sub-datasets/filters are not created here.",
                        "graph:write", false, createArgs, (userId, a) -> withPreview(userId, tx.execute(status -> createGraph(userId, a)))),

                McpTool.write("update_graph", "Edit a graph",
                        "Change a graph's name, chart type, column mapping or filters. Only the fields you pass change; pass an empty string to clear a "
                                + "column field. Column names are checked against the dataset. The preview image is redrawn and stored right away "
                                + "(the result's previewImage says whether that worked).",
                        "graph:write", true, updateArgs, (userId, a) -> withPreview(userId, updateGraph(userId, a))));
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
        out.put("previewImage", "pending");
        return out;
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
