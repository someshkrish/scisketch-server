package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.FileService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.logging.Logger;

@RestController
@RequestMapping({"/graphs", "/api/graphs"})
public class GraphController {

    private static final Logger LOGGER = Logger.getLogger(GraphController.class.getName());

    private final GraphRepository graphRepository;
    private final GraphConfigRepository graphConfigRepository;
    private final GraphStyleOverrideRepository graphStyleOverrideRepository;
    private final SubDatasetRepository subDatasetRepository;
    private final UsersRepository usersRepository;
    private final SketchRepository sketchRepository;
    private final FileService fileService;
    private final AccessControlService accessControlService;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public GraphController(GraphRepository graphRepository,
                           GraphConfigRepository graphConfigRepository,
                           GraphStyleOverrideRepository graphStyleOverrideRepository,
                           SubDatasetRepository subDatasetRepository,
                           UsersRepository usersRepository,
                           SketchRepository sketchRepository,
                           FileService fileService,
                           AccessControlService accessControlService,
                           @Value("${s3.bucket:protein-assets}") String bucket) {
        this.graphRepository = graphRepository;
        this.graphConfigRepository = graphConfigRepository;
        this.graphStyleOverrideRepository = graphStyleOverrideRepository;
        this.subDatasetRepository = subDatasetRepository;
        this.usersRepository = usersRepository;
        this.sketchRepository = sketchRepository;
        this.fileService = fileService;
        this.accessControlService = accessControlService;
        this.bucket = bucket;
    }

    @TokenScope("graph:read")
    @GetMapping
    public ResponseEntity<?> listGraphs(
            @AuthenticationPrincipal String userId,
            @RequestParam String projectId,
            @RequestParam(required = false) String datasetId,
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir) {
        try {
            resolveUser(userId);
            requireProjectAccess(projectId, userId, AccessLevel.VIEW);

            String sortField = "createdAt";
            if ("updatedAt".equalsIgnoreCase(sortBy) || "name".equalsIgnoreCase(sortBy)) {
                sortField = sortBy;
            }

            Sort.Direction direction = Sort.Direction.DESC;
            if ("asc".equalsIgnoreCase(sortDir)) {
                direction = Sort.Direction.ASC;
            }

            Sort sort = Sort.by(direction, sortField);
            Pageable pageable = PageRequest.of(page, size, sort);

            String cleanDatasetId = datasetId;
            if (cleanDatasetId != null && (cleanDatasetId.isBlank() || "all".equalsIgnoreCase(cleanDatasetId))) {
                cleanDatasetId = null;
            }

            String cleanSearch = search;
            if (cleanSearch != null && !cleanSearch.isBlank()) {
                cleanSearch = "%" + cleanSearch.trim().toLowerCase() + "%";
            } else {
                cleanSearch = null;
            }

            Page<Graph> graphs = graphRepository.searchGraphs(projectId, cleanDatasetId, cleanSearch, pageable);
            Page<Map<String, Object>> responsePage = graphs.map(this::mapGraphToResponseMap);

            return ResponseEntity.ok(responsePage);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to list graphs: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @TokenScope("graph:read")
    @GetMapping("/{id}/edit-context")
    public ResponseEntity<?> getEditContext(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            resolveUser(userId);

            Graph graph = graphRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
            requireGraphAccess(graph, userId, AccessLevel.VIEW);

            // Check config
            GraphConfig config = graph.getConfig();
            if (config == null) {
                config = new GraphConfig();
                config.setGraph(graph);
                config.setyAxes("[]");
                config.setDataLayout("long");
                config = graphConfigRepository.save(config);
                graph.setConfig(config);
            }

            // Check subDataset
            SubDataset subDataset = graph.getSubDataset();
            if (subDataset == null) {
                subDataset = new SubDataset();
                subDataset.setDataset(graph.getDataset());
                subDataset.setOrg(graph.getDataset().getOrg());
                subDataset.setName("SubData for " + graph.getName());

                String uuid = UUID.randomUUID().toString();
                String s3Key = "sub_datasets/sub_" + uuid + ".json";

                String skeleton = "{\"columns\":[],\"rows\":[]}";
                subDataset.setFile(fileService.upload(bucket, s3Key, skeleton.getBytes(StandardCharsets.UTF_8),
                        "application/json", graph.getDataset().getOwner(), FileCategory.DATASET));
                subDataset.setTableFormat("xy");
                subDataset.setInternal(true);
                
                subDataset = subDatasetRepository.save(subDataset);
                graph.setSubDataset(subDataset);
                graphRepository.save(graph);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            
            // Map Graph
            Map<String, Object> graphMap = new LinkedHashMap<>();
            graphMap.put("id", graph.getId());
            graphMap.put("name", graph.getName());
            graphMap.put("type", graph.getType());
            graphMap.put("image_url", graph.getImageFile() != null ? "/api/s3/download/" + graph.getImageFile().getId() : null);
            graphMap.put("dataset_id", graph.getDataset().getId());

            List<Map<String, Object>> filtersList = new ArrayList<>();
            if (graph.getFilters() != null) {
                for (GraphFilter gf : graph.getFilters()) {
                    Map<String, Object> fMap = new LinkedHashMap<>();
                    fMap.put("column", gf.getColumnName());
                    fMap.put("operator", gf.getOperator());
                    fMap.put("selectedValues", parseJsonArray(gf.getFilterValue()));
                    filtersList.add(fMap);
                }
            }
            graphMap.put("filters", filtersList);

            response.put("graph", graphMap);

            // Map Config
            Map<String, Object> configMap = new LinkedHashMap<>();
            configMap.put("x_axis", config.getxAxis());
            configMap.put("y_axes", parseJsonArray(config.getyAxes()));
            configMap.put("grouping", config.getGrouping());
            configMap.put("category", config.getCategory());
            configMap.put("value", config.getValue());
            configMap.put("data_layout", config.getDataLayout());
            configMap.put("style_overrides", mapStyleOverrideToMap(config.getStyleOverride()));
            response.put("config", configMap);

            // Map SubDataset
            Map<String, Object> subMap = new LinkedHashMap<>();
            subMap.put("id", subDataset.getId());
            subMap.put("name", subDataset.getName());
            subMap.put("file_path", subDataset.getFile() != null ? subDataset.getFile().getId() : null);
            subMap.put("table_format", subDataset.getTableFormat());
            response.put("sub_dataset", subMap);

            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to retrieve graph edit context: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    /** A graph is content inside a shared Sketch (its dataset's project), not a peer
     * resource -- access follows the project's sharing, same principle as
     * DatasetController.requireDatasetAccess. */
    private void requireGraphAccess(Graph graph, String userId, AccessLevel minLevel) {
        Dataset dataset = graph.getDataset();
        String projectId = dataset != null ? dataset.getProjectId() : null;
        if (projectId == null || projectId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found");
        }
        accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, minLevel);
    }

    /** Graphs are listed by project (a Sketch id); ensure the caller has at least minLevel access. */
    private void requireProjectAccess(String projectId, String userId, AccessLevel minLevel) {
        accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, minLevel);
    }

    private Map<String, Object> mapGraphToResponseMap(Graph g) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", g.getId());
        map.put("name", g.getName());
        map.put("type", g.getType());
        map.put("image_url", g.getImageFile() != null ? "/api/s3/download/" + g.getImageFile().getId() : null);

        SubDataset sub = g.getSubDataset();
        if (sub != null) {
            map.put("sub_dataset_id", sub.getId());
            map.put("sub_dataset_name", sub.getName());
            map.put("sub_dataset_file_path", sub.getFile() != null ? sub.getFile().getId() : null);
        } else {
            map.put("sub_dataset_id", null);
            map.put("sub_dataset_name", null);
            map.put("sub_dataset_file_path", null);
        }

        Dataset dataset = g.getDataset();
        map.put("dataset_id", dataset.getId());
        map.put("dataset_name", dataset.getName());
        map.put("project_id", dataset.getProjectId());
        map.put("created_at", g.getCreatedAt() != null ? g.getCreatedAt().atZone(ZoneId.systemDefault()).toInstant().toString() : null);
        map.put("updated_at", g.getUpdatedAt() != null ? g.getUpdatedAt().atZone(ZoneId.systemDefault()).toInstant().toString() : null);

        List<Map<String, Object>> filtersList = new ArrayList<>();
        if (g.getFilters() != null) {
            for (GraphFilter gf : g.getFilters()) {
                Map<String, Object> fMap = new LinkedHashMap<>();
                fMap.put("column", gf.getColumnName());
                fMap.put("operator", gf.getOperator());
                fMap.put("selectedValues", parseJsonArray(gf.getFilterValue()));
                filtersList.add(fMap);
            }
        }
        map.put("filters", filtersList);

        return map;
    }

    private List<String> parseJsonArray(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            if (node.isArray()) {
                List<String> list = new ArrayList<>();
                for (JsonNode item : node) {
                    list.add(item.asText());
                }
                return list;
            }
        } catch (Exception e) {
            // ignore
        }
        return Collections.emptyList();
    }

    private JsonNode parseJsonObject(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        try {
            resolveUser(userId);
            Graph graph = graphRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
            requireGraphAccess(graph, userId, AccessLevel.EDIT);

            if (body.containsKey("name")) {
                graph.setName((String) body.get("name"));
            }
            if (body.containsKey("type")) {
                graph.setType((String) body.get("type"));
            }
            if (body.containsKey("image_url") || body.containsKey("imageUrl") || body.containsKey("image")) {
                String img = (String) body.get("image_url");
                if (img == null) img = (String) body.get("imageUrl");
                if (img == null) img = (String) body.get("image");
                graph.setImageFile(fileService.resolveGraphImageReference(img, bucket, graph.getDataset().getOwner()));
            }

            // Update config
            GraphConfig config = graph.getConfig();
            boolean configModified = false;

            if (body.containsKey("config")) {
                Map<String, Object> configVal = (Map<String, Object>) body.get("config");
                if (config == null) {
                    config = new GraphConfig();
                    config.setGraph(graph);
                }
                config.setxAxis((String) configVal.get("xAxis"));
                
                Object yAxesObj = configVal.get("yAxes");
                if (yAxesObj instanceof List) {
                    config.setyAxes(objectMapper.writeValueAsString(yAxesObj));
                }
                config.setGrouping((String) configVal.get("grouping"));
                config.setCategory((String) configVal.get("category"));
                config.setValue((String) configVal.get("value"));
                config.setDataLayout((String) configVal.get("dataLayout"));
                configModified = true;
            }

            Object styleObj = body.get("styleOverrides");
            if (styleObj == null && body.containsKey("config")) {
                Map<String, Object> configVal = (Map<String, Object>) body.get("config");
                styleObj = configVal.get("styleOverrides");
            }

            if (styleObj != null) {
                if (config == null) {
                    config = new GraphConfig();
                    config.setGraph(graph);
                }
                saveOrUpdateStyleOverride(config, styleObj);
                configModified = true;
            }

            if (config != null && configModified) {
                graphConfigRepository.save(config);
            }

            // Update filters
            if (body.containsKey("filters")) {
                graph.getFilters().clear();
                List<Map<String, Object>> filtersVal = (List<Map<String, Object>>) body.get("filters");
                if (filtersVal != null) {
                    for (Map<String, Object> fMap : filtersVal) {
                        String col = (String) fMap.get("column");
                        List<String> selectedVals = (List<String>) fMap.get("selectedValues");
                        if (col == null || selectedVals == null) continue;

                        GraphFilter gf = new GraphFilter();
                        gf.setGraph(graph);
                        gf.setColumnName(col);
                        gf.setOperator("IN");
                        gf.setFilterValue(objectMapper.writeValueAsString(selectedVals));
                        graph.getFilters().add(gf);
                    }
                }
            }

            graph = graphRepository.save(graph);
            return ResponseEntity.ok(mapGraphToResponseMap(graph));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to update graph " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteGraph(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            resolveUser(userId);
            Graph graph = graphRepository.findById(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Graph not found"));
            requireGraphAccess(graph, userId, AccessLevel.EDIT);
            graphRepository.delete(graph);
            return ResponseEntity.noContent().build();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete graph " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    private Map<String, Object> mapStyleOverrideToMap(GraphStyleOverride style) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (style == null) {
            return map;
        }
        if (style.getTitle() != null) map.put("title", style.getTitle());
        
        // Output camelCase
        if (style.getxLabel() != null) map.put("xLabel", style.getxLabel());
        if (style.getyLabel() != null) map.put("yLabel", style.getyLabel());
        if (style.getCategoryLabel() != null) map.put("categoryLabel", style.getCategoryLabel());
        if (style.getValueLabel() != null) map.put("valueLabel", style.getValueLabel());
        if (style.getTitleFontSize() != null) map.put("titleFontSize", style.getTitleFontSize());
        if (style.getTitleFontWeight() != null) map.put("titleFontWeight", style.getTitleFontWeight());
        if (style.getAxisFontSize() != null) map.put("axisFontSize", style.getAxisFontSize());
        if (style.getAxisFontWeight() != null) map.put("axisFontWeight", style.getAxisFontWeight());
        if (style.getTickFontSize() != null) map.put("tickFontSize", style.getTickFontSize());
        if (style.getSelectedPalette() != null) map.put("selectedPalette", style.getSelectedPalette());
        if (style.getBgColor() != null) map.put("bgColor", style.getBgColor());
        if (style.getGridColor() != null) map.put("gridColor", style.getGridColor());
        if (style.getShowGrid() != null) map.put("showGrid", style.getShowGrid());
        if (style.getLegendPosition() != null) map.put("legendPosition", style.getLegendPosition());
        if (style.getTextColor() != null) map.put("textColor", style.getTextColor());
        if (style.getFontFamily() != null) map.put("fontFamily", style.getFontFamily());
        if (style.getFontStyle() != null) map.put("fontStyle", style.getFontStyle());
        
        if (style.getColors() != null) {
            map.put("colors", parseJsonArray(style.getColors()));
        }
        return map;
    }

    private void saveOrUpdateStyleOverride(GraphConfig config, Object styleObj) {
        if (styleObj == null) {
            return;
        }

        Map<?, ?> styleMap;
        if (styleObj instanceof Map) {
            styleMap = (Map<?, ?>) styleObj;
        } else {
            try {
                styleMap = objectMapper.convertValue(styleObj, Map.class);
            } catch (Exception e) {
                LOGGER.warning("Failed to convert style overrides object: " + e.getMessage());
                return;
            }
        }

        GraphStyleOverride style = config.getStyleOverride();
        if (style == null) {
            style = new GraphStyleOverride();
            style.setGraphConfig(config);
            config.setStyleOverride(style);
        }

        style.setTitle(clamp(getStringValue(styleMap, "title", "title"), 255));
        style.setxLabel(clamp(getStringValue(styleMap, "xLabel", "x_label"), 255));
        style.setyLabel(clamp(getStringValue(styleMap, "yLabel", "y_label"), 255));
        style.setCategoryLabel(clamp(getStringValue(styleMap, "categoryLabel", "category_label"), 255));
        style.setValueLabel(clamp(getStringValue(styleMap, "valueLabel", "value_label"), 255));
        style.setTitleFontSize(getIntegerValue(styleMap, "titleFontSize", "title_fontsize"));
        style.setTitleFontWeight(clamp(getStringValue(styleMap, "titleFontWeight", "title_fontweight"), 50));
        style.setAxisFontSize(getIntegerValue(styleMap, "axisFontSize", "axis_fontsize"));
        style.setAxisFontWeight(clamp(getStringValue(styleMap, "axisFontWeight", "axis_fontweight"), 50));
        style.setTickFontSize(getIntegerValue(styleMap, "tickFontSize", "tick_fontsize"));
        style.setSelectedPalette(clamp(getStringValue(styleMap, "selectedPalette", "selected_palette"), 100));
        style.setBgColor(clamp(getStringValue(styleMap, "bgColor", "bg_color"), 50));
        style.setGridColor(clamp(getStringValue(styleMap, "gridColor", "grid_color"), 50));
        style.setShowGrid(getBooleanValue(styleMap, "showGrid", "show_grid"));
        style.setLegendPosition(clamp(getStringValue(styleMap, "legendPosition", "legend_position"), 50));
        style.setTextColor(clamp(getStringValue(styleMap, "textColor", "text_color"), 50));
        style.setFontFamily(clamp(getStringValue(styleMap, "fontFamily", "font_family"), 100));
        style.setFontStyle(clamp(getStringValue(styleMap, "fontStyle", "font_style"), 50));

        Object colorsObj = styleMap.get("colors");
        if (colorsObj != null) {
            try {
                style.setColors(objectMapper.writeValueAsString(colorsObj));
            } catch (Exception e) {
                LOGGER.warning("Failed to serialize colors array: " + e.getMessage());
            }
        } else {
            style.setColors(null);
        }

        graphStyleOverrideRepository.save(style);
    }

    /** Truncates to the backing varchar width so an oversized value can never fail the whole save. */
    private String clamp(String val, int max) {
        return val != null && val.length() > max ? val.substring(0, max) : val;
    }

    private String getStringValue(Map<?, ?> map, String camelKey, String snakeKey) {
        Object val = map.get(camelKey);
        if (val == null) {
            val = map.get(snakeKey);
        }
        return val != null ? val.toString() : null;
    }

    private Integer getIntegerValue(Map<?, ?> map, String camelKey, String snakeKey) {
        Object val = map.get(camelKey);
        if (val == null) {
            val = map.get(snakeKey);
        }
        if (val instanceof Number) {
            return ((Number) val).intValue();
        } else if (val != null) {
            try {
                return Integer.parseInt(val.toString());
            } catch (NumberFormatException e) {
                // ignore
            }
        }
        return null;
    }

    private Boolean getBooleanValue(Map<?, ?> map, String camelKey, String snakeKey) {
        Object val = map.get(camelKey);
        if (val == null) {
            val = map.get(snakeKey);
        }
        if (val instanceof Boolean) {
            return (Boolean) val;
        } else if (val != null) {
            return Boolean.parseBoolean(val.toString());
        }
        return null;
    }
}
