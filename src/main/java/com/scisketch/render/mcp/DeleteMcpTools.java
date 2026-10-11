package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.controller.v1.DatasetController;
import com.scisketch.render.controller.v1.FolderController;
import com.scisketch.render.controller.v1.GraphController;
import com.scisketch.render.controller.v1.SketchController;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Whole-object deletes: sketch, folder, dataset, graph. Each needs its own {@code :delete} scope (never in a preset),
 * runs through the existing controller (so ownership/edit rules and clean-up of files, exports and references are
 * exactly the web app's -- e.g. only a sketch's owner can delete it, and a published template must be unpublished first),
 * and requires {@code confirmName}: the object's exact current name. That second, explicit argument shows up in the
 * client's approval prompt and makes a blind or hallucinated delete fail before anything is touched.
 *
 * <p>Deleting is permanent: there is no trash. Nothing here is ever reachable with a token that lacks the delete scope.</p>
 */
@Component
public class DeleteMcpTools implements McpToolProvider {
    private static final String WARNING = "PERMANENT: it cannot be undone and there is no trash. Only do this when the user explicitly asked "
            + "for this exact item to be deleted. Needs the delete permission, and `confirmName` must equal the item's current name exactly.";

    private final ObjectMapper mapper;
    private final SketchController sketches;
    private final FolderController folders;
    private final DatasetController datasets;
    private final GraphController graphs;

    public DeleteMcpTools(ObjectMapper mapper, SketchController sketches, FolderController folders,
            DatasetController datasets, GraphController graphs) {
        this.mapper = mapper;
        this.sketches = sketches;
        this.folders = folders;
        this.datasets = datasets;
        this.graphs = graphs;
    }

    private static ToolArg confirm(String what) {
        return ToolArg.requiredString("confirmName", "The " + what + "'s exact current name, to confirm", 255);
    }

    @Override
    public List<McpTool> tools() {
        return List.of(
                McpTool.write("delete_sketch", "Delete a sketch",
                        "Delete an entire illustration or poster, including its saved content, thumbnails and exports. Only its owner can. " + WARNING,
                        "sketch:delete", true,
                        List.of(ToolArg.id("sketchId", "The sketch to delete", true), confirm("sketch")),
                        (caller, a) -> {
                            JsonNode info = McpSupport.body(mapper, sketches.getSketch(caller.userId(), a.str("sketchId")));
                            requireName("sketch", info.path("name").asText(), a.str("confirmName"));
                            McpSupport.body(mapper, sketches.deleteSketch(caller.userId(), a.str("sketchId")));
                            return deleted("sketch", a.str("sketchId"), info.path("name").asText());
                        }),

                McpTool.write("delete_folder", "Delete a folder",
                        "Delete a folder. Its sketches are NOT deleted: they move to the top level. " + WARNING,
                        "sketch:delete", true,
                        List.of(ToolArg.id("folderId", "The folder to delete", true), confirm("folder")),
                        (caller, a) -> {
                            String name = null;
                            for (JsonNode f : McpBounds.content(McpSupport.body(mapper, folders.listFolders(caller.userId())))) {
                                if (a.str("folderId").equals(f.path("id").asText())) name = f.path("name").asText();
                            }
                            if (name == null) throw new McpToolException("Not found.");
                            requireName("folder", name, a.str("confirmName"));
                            McpSupport.body(mapper, folders.deleteFolder(caller.userId(), a.str("folderId")));
                            return deleted("folder", a.str("folderId"), name);
                        }),

                McpTool.write("delete_dataset", "Delete a dataset",
                        "Delete a dataset (one sheet) and, with it, the graphs built on it. " + WARNING,
                        "dataset:delete", true,
                        List.of(ToolArg.id("datasetId", "The dataset to delete", true), confirm("dataset")),
                        (caller, a) -> {
                            JsonNode info = McpSupport.body(mapper, datasets.getDataset(caller.userId(), a.str("datasetId")));
                            requireName("dataset", info.path("name").asText(), a.str("confirmName"));
                            McpSupport.body(mapper, datasets.deleteDataset(caller.userId(), a.str("datasetId")));
                            return deleted("dataset", a.str("datasetId"), info.path("name").asText());
                        }),

                McpTool.write("delete_graph", "Delete a graph",
                        "Delete one graph (its configuration and preview). The dataset it was built on is kept. " + WARNING,
                        "graph:delete", true,
                        List.of(ToolArg.id("graphId", "The graph to delete", true), confirm("graph")),
                        (caller, a) -> {
                            JsonNode ctx = McpSupport.body(mapper, graphs.getEditContext(caller.userId(), a.str("graphId")));
                            String name = ctx.path("graph").path("name").asText();
                            requireName("graph", name, a.str("confirmName"));
                            McpSupport.body(mapper, graphs.deleteGraph(caller.userId(), a.str("graphId")));
                            return deleted("graph", a.str("graphId"), name);
                        }));
    }

    private static void requireName(String what, String actual, String confirmed) {
        if (!actual.equals(confirmed)) {
            throw new McpToolException("Nothing was deleted: confirmName does not match this " + what + "'s current name, which is \""
                    + McpBounds.clip(actual, 120) + "\". Only retry if the user really asked to delete this " + what + ".");
        }
    }

    private static Map<String, Object> deleted(String kind, String id, String name) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("deleted", true);
        out.put("kind", kind);
        out.put("id", id);
        out.put("name", McpBounds.clip(name, 120));
        return out;
    }
}
