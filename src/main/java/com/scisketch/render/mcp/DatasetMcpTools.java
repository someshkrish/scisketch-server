package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.scisketch.render.controller.v1.DatasetController;
import com.scisketch.render.modal.Dataset;
import com.scisketch.render.repository.DatasetRepository;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.scisketch.render.mcp.McpBounds.NOTE_UNTRUSTED;

/**
 * Creates a dataset (one sheet) from pasted CSV text, inside a sketch the user can edit. The CSV is parsed and
 * sanitised first ({@link CsvData}) and then goes through {@link DatasetController#uploadFile}, the very code path the
 * web upload uses -- so the edit-access check on the sketch, storage quota, type detection and the stored format are
 * all the web app's. For a multi-sheet workbook, upload it in the SciSketch UI; this tool is for data Claude is given.
 */
@Component
public class DatasetMcpTools implements McpToolProvider {
    /** The dataset takes its name from the file name, so keep it to characters that are safe in one. */
    private static final Pattern NAME = Pattern.compile("^[\\p{L}\\p{N} _.()\\-]{1,80}$");

    private final ObjectMapper mapper;
    private final DatasetController datasets;
    private final DatasetRepository datasetRepository;

    public DatasetMcpTools(ObjectMapper mapper, DatasetController datasets, DatasetRepository datasetRepository) {
        this.mapper = mapper;
        this.datasets = datasets;
        this.datasetRepository = datasetRepository;
    }

    @Override
    public List<McpTool> tools() {
        return List.of(McpTool.write("create_dataset", "Create a dataset from CSV text",
                "Create a dataset (one sheet) in a sketch from CSV text: a header row, then data rows (up to " + CsvData.MAX_ROWS + " rows, "
                        + CsvData.MAX_COLUMNS + " columns). Comma, semicolon or tab separated. Use it for data the user gave you; for a file or a "
                        + "multi-sheet workbook the user uploads in SciSketch (Graphs > Data > + > Upload dataset). Cells that start with = + @ "
                        + "(or - when not a number) are prefixed with an apostrophe so they can't run as spreadsheet formulas. "
                        + "Afterwards use get_dataset_columns and create_graph.",
                "dataset:write", false,
                List.of(ToolArg.id("sketchId", "The sketch (project) the dataset belongs to", true),
                        ToolArg.requiredString("name", "Dataset name: letters, digits, spaces and _ . ( ) - only, up to 80 characters", 80),
                        ToolArg.requiredText("csv", "The CSV text, header row first", 300_000)),
                (caller, a) -> create(caller.userId(), a)));
    }

    private Object create(String userId, ToolArgs a) {
        String name = a.str("name").trim();
        if (!NAME.matcher(name).matches()) {
            throw new McpToolException("'name' may only contain letters, digits, spaces and _ . ( ) - (up to 80 characters).");
        }
        CsvData data = CsvData.parse(a.str("csv"));

        ByteArrayMultipartFile file = new ByteArrayMultipartFile(name + ".csv", "text/csv", data.toCsv().getBytes(StandardCharsets.UTF_8));
        // uploadFile checks EDIT access on the sketch, quota and format; a 4xx/5xx comes back as a mapped message.
        JsonNode uploaded = McpSupport.body(mapper, datasets.uploadFile(userId, file, a.str("sketchId")));

        String id = null;
        for (Dataset d : datasetRepository.findByProjectIdOrderByCreatedAtDesc(a.str("sketchId"))) {
            if (name.equals(d.getName())) {
                id = d.getId();
                break;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("note", NOTE_UNTRUSTED);
        out.put("id", id);
        out.put("name", name);
        out.put("sketchId", a.str("sketchId"));
        out.put("rows", data.rows.size());
        out.put("columns", data.columns);
        out.put("neutralizedFormulaCells", data.neutralizedCells);
        out.put("status", uploaded.path("status").asText("PROCESSED"));
        return out;
    }
}
