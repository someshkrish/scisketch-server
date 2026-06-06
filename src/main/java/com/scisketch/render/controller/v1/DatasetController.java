package com.scisketch.render.controller.v1;

import com.scisketch.render.modal.Analysis;
import com.scisketch.render.modal.Dataset;
import com.scisketch.render.modal.Users;
import com.scisketch.render.modal.Sketch;
import com.scisketch.render.repository.AnalysisRepository;
import com.scisketch.render.repository.DatasetRepository;
import com.scisketch.render.repository.UsersRepository;
import com.scisketch.render.repository.SketchRepository;
import com.scisketch.render.service.S3Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import org.apache.poi.ss.usermodel.*;
import java.io.InputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.logging.Logger;

@RestController
@RequestMapping("/datasets")
public class DatasetController {

    private static final Logger LOGGER = Logger.getLogger(DatasetController.class.getName());

    private final DatasetRepository datasetRepository;
    private final AnalysisRepository analysisRepository;
    private final UsersRepository usersRepository;
    private final SketchRepository sketchRepository;
    private final S3Service s3Service;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DatasetController(DatasetRepository datasetRepository,
                             AnalysisRepository analysisRepository,
                             UsersRepository usersRepository,
                             SketchRepository sketchRepository,
                             S3Service s3Service,
                             @Value("${s3.bucket:protein-assets}") String bucket) {
        this.datasetRepository = datasetRepository;
        this.analysisRepository = analysisRepository;
        this.usersRepository = usersRepository;
        this.sketchRepository = sketchRepository;
        this.s3Service = s3Service;
        this.bucket = bucket;
    }

    @GetMapping
    public ResponseEntity<?> listDatasets(@AuthenticationPrincipal String userId) {
        try {
            Users user = resolveUser(userId);
            List<Dataset> datasets = datasetRepository.findByOwnerOrderByCreatedAtDesc(user);
            List<Map<String, Object>> response = new ArrayList<>();
            for (Dataset d : datasets) {
                response.add(parseDatasetToMap(d));
            }
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            LOGGER.severe("Failed to list datasets: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping
    public ResponseEntity<?> createDataset(
            @AuthenticationPrincipal String userId,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);
            String name = (String) body.get("name");
            Object dataVal = body.get("data");
            String projectId = (String) body.get("project_id");
            Object metaVal = body.get("project_metadata");

            if (name == null || name.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }
            if (dataVal == null) {
                return ResponseEntity.badRequest().body(Map.of("error", "Data is required"));
            }

            List<Map<String, Object>> dataRows = new ArrayList<>();
            if (dataVal instanceof List) {
                dataRows = (List<Map<String, Object>>) dataVal;
            }

            List<String> headers = new ArrayList<>();
            if (metaVal instanceof Map) {
                Map<String, Object> metaMap = (Map<String, Object>) metaVal;
                if (metaMap.containsKey("columns")) {
                    headers = (List<String>) metaMap.get("columns");
                }
            }
            if (headers == null || headers.isEmpty()) {
                if (!dataRows.isEmpty()) {
                    headers = new ArrayList<>(dataRows.get(0).keySet());
                } else {
                    headers = Collections.emptyList();
                }
            }

            Map<String, Object> sheetMap = new LinkedHashMap<>();
            sheetMap.put("subdatasetdata", dataRows);
            sheetMap.put("subdatasetcolumnname", headers);
            sheetMap.put("data", dataRows);
            sheetMap.put("columns", headers);
            sheetMap.put("graphs", Collections.emptyList());
            sheetMap.put("analyses", Collections.emptyList());

            String jsonString = objectMapper.writeValueAsString(sheetMap);
            String s3Key = "datasets/" + userId + "/" + projectId + "/" + UUID.randomUUID().toString() + "_" + name + ".json";
            s3Service.uploadBytes(bucket, s3Key, jsonString.getBytes(StandardCharsets.UTF_8), "application/json");

            Dataset dataset = new Dataset();
            dataset.setOwner(user);
            dataset.setName(name);
            dataset.setProjectId(projectId);
            dataset.setData(s3Key);

            if (metaVal != null) {
                Map<String, Object> metaMap = new HashMap<>((Map<String, Object>) metaVal);
                metaMap.put("columns", headers);
                dataset.setProjectMetadata(objectMapper.writeValueAsString(metaMap));
            } else {
                Map<String, Object> metaMap = new HashMap<>();
                metaMap.put("columns", headers);
                metaMap.put("columnTypes", Collections.emptyList());
                metaMap.put("tableFormat", "xy");
                dataset.setProjectMetadata(objectMapper.writeValueAsString(metaMap));
            }

            dataset = datasetRepository.save(dataset);
            return ResponseEntity.status(HttpStatus.CREATED).body(parseDatasetToMap(dataset));
        } catch (Exception e) {
            LOGGER.severe("Failed to create dataset: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getDataset(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(id, user);
            return ResponseEntity.ok(parseDatasetToMap(dataset));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> updateDataset(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(id, user);

            if (body.containsKey("name")) {
                dataset.setName((String) body.get("name"));
            }
            if (body.containsKey("project_id")) {
                dataset.setProjectId((String) body.get("project_id"));
            }
            if (body.containsKey("project_metadata")) {
                dataset.setProjectMetadata(objectMapper.writeValueAsString(body.get("project_metadata")));
            }
            if (body.containsKey("data")) {
                Object dataVal = body.get("data");
                List<Map<String, Object>> dataRows = new ArrayList<>();
                if (dataVal instanceof List) {
                    dataRows = (List<Map<String, Object>>) dataVal;
                }

                List<String> headers = new ArrayList<>();
                if (body.containsKey("project_metadata")) {
                    Map<String, Object> metaMap = (Map<String, Object>) body.get("project_metadata");
                    if (metaMap.containsKey("columns")) {
                        headers = (List<String>) metaMap.get("columns");
                    }
                } else {
                    try {
                        JsonNode metaNode = objectMapper.readTree(dataset.getProjectMetadata());
                        if (metaNode.has("columns")) {
                            for (JsonNode node : metaNode.get("columns")) {
                                headers.add(node.asText());
                            }
                        }
                    } catch (Exception e) {
                        // ignore
                    }
                }
                if (headers.isEmpty()) {
                    if (!dataRows.isEmpty()) {
                        headers = new ArrayList<>(dataRows.get(0).keySet());
                    } else {
                        headers = Collections.emptyList();
                    }
                }

                Map<String, Object> sheetMap = new LinkedHashMap<>();
                sheetMap.put("subdatasetdata", dataRows);
                sheetMap.put("subdatasetcolumnname", headers);
                sheetMap.put("data", dataRows);
                sheetMap.put("columns", headers);
                sheetMap.put("graphs", Collections.emptyList());
                sheetMap.put("analyses", Collections.emptyList());

                String jsonString = objectMapper.writeValueAsString(sheetMap);
                String s3Key = dataset.getData();
                if (s3Key == null || s3Key.isBlank() || !s3Key.startsWith("datasets/")) {
                    s3Key = "datasets/" + userId + "/" + dataset.getProjectId() + "/" + UUID.randomUUID().toString() + "_" + dataset.getName() + ".json";
                    dataset.setData(s3Key);
                }
                s3Service.uploadBytes(bucket, s3Key, jsonString.getBytes(StandardCharsets.UTF_8), "application/json");
            }

            dataset = datasetRepository.save(dataset);
            return ResponseEntity.ok(parseDatasetToMap(dataset));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to update dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteDataset(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(id, user);
            datasetRepository.delete(dataset);
            return ResponseEntity.noContent().build();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/project/{projectId}")
    public ResponseEntity<?> getProjectDatasets(
            @AuthenticationPrincipal String userId,
            @PathVariable String projectId) {
        try {
            Users user = resolveUser(userId);

            String workspaceName = "Graph Workspace";
            Optional<Sketch> sketchOpt = sketchRepository.findById(projectId);
            if (sketchOpt.isPresent()) {
                workspaceName = sketchOpt.get().getName();
            }

            List<Dataset> datasets = datasetRepository.findByProjectIdAndOwnerOrderByCreatedAtDesc(projectId, user);
            datasets.sort(Comparator.comparing(Dataset::getCreatedAt));

            List<Map<String, Object>> sheetsList = new ArrayList<>();
            for (Dataset d : datasets) {
                Map<String, Object> sheetMap = new LinkedHashMap<>();
                sheetMap.put("id", d.getId());
                sheetMap.put("name", d.getName());
                sheetMap.put("fileId", d.getData());
                if (d.getProjectMetadata() != null && !d.getProjectMetadata().isBlank()) {
                    sheetMap.put("project_metadata", objectMapper.readTree(d.getProjectMetadata()));
                } else {
                    sheetMap.put("project_metadata", objectMapper.createObjectNode());
                }
                sheetsList.add(sheetMap);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("workspaceName", workspaceName);
            response.put("sheetsCount", sheetsList.size());
            response.put("sheets", sheetsList);

            return ResponseEntity.ok(response);
        } catch (Exception e) {
            LOGGER.severe("Failed to get project datasets: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/{id}/analyses")
    public ResponseEntity<?> createAnalysis(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(id, user);

            String name = (String) body.get("name");
            String analysisType = (String) body.get("analysis_type");

            if (name == null || name.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Name is required"));
            }
            if (analysisType == null || analysisType.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Analysis type is required"));
            }

            Analysis analysis = new Analysis();
            analysis.setDataset(dataset);
            analysis.setName(name);
            analysis.setAnalysisType(analysisType);

            if (body.containsKey("source_cols")) {
                analysis.setSourceCols(objectMapper.writeValueAsString(body.get("source_cols")));
            }
            if (body.containsKey("params")) {
                analysis.setParams(objectMapper.writeValueAsString(body.get("params")));
            }
            if (body.containsKey("report")) {
                analysis.setReport(objectMapper.writeValueAsString(body.get("report")));
            }
            if (body.containsKey("graph")) {
                analysis.setGraph(objectMapper.writeValueAsString(body.get("graph")));
            }

            analysis = analysisRepository.save(analysis);
            return ResponseEntity.status(HttpStatus.CREATED).body(parseAnalysisToMap(analysis));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to save analysis for dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @GetMapping("/{id}/analyses")
    public ResponseEntity<?> getDatasetAnalyses(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(id, user);

            List<Analysis> analyses = analysisRepository.findByDataset(dataset);
            List<Map<String, Object>> response = new ArrayList<>();
            for (Analysis a : analyses) {
                response.add(parseAnalysisToMap(a));
            }
            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to list analyses for dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @DeleteMapping("/{datasetId}/analyses/{analysisId}")
    public ResponseEntity<?> deleteAnalysis(
            @AuthenticationPrincipal String userId,
            @PathVariable String datasetId,
            @PathVariable String analysisId) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDataset(datasetId, user);

            Analysis analysis = analysisRepository.findById(analysisId)
                    .filter(a -> a.getDataset().getId().equals(dataset.getId()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis not found"));

            analysisRepository.delete(analysis);
            return ResponseEntity.noContent().build();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete analysis " + analysisId + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/upload")
    public ResponseEntity<?> uploadFile(
            @AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "project_id", required = false) String projectId) {
        try {
            Users user = resolveUser(userId);

            if (file.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", "File is empty"));
            }

            String filename = file.getOriginalFilename();
            String s3Key = "datasets/" + UUID.randomUUID().toString() + "_" + filename;

            if (projectId != null && !projectId.isBlank()) {
                String ext = "";
                if (filename != null && filename.contains(".")) {
                    ext = filename.substring(filename.lastIndexOf('.') + 1).toLowerCase();
                }
                try (InputStream is = file.getInputStream()) {
                    if ("csv".equals(ext)) {
                        parseAndUploadCsv(is, userId, projectId, user, filename);
                    } else if ("xlsx".equals(ext) || "xls".equals(ext)) {
                        parseAndUploadExcel(is, userId, projectId, user, filename);
                    } else {
                        return ResponseEntity.badRequest().body(Map.of("error", "Unsupported file type: " + ext));
                    }
                }
                return ResponseEntity.ok(Map.of(
                        "status", "PROCESSED",
                        "filename", filename
                ));
            } else {
                byte[] data = file.getBytes();
                s3Service.uploadBytes(bucket, s3Key, data, file.getContentType());

                return ResponseEntity.ok(Map.of(
                        "s3_key", s3Key,
                        "filename", filename
                ));
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to upload dataset file: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private void parseAndUploadExcel(InputStream is, String userId, String projectId, Users user, String originalFilename) throws Exception {
        try (Workbook workbook = WorkbookFactory.create(is)) {
            int sheetCount = workbook.getNumberOfSheets();
            DataFormatter formatter = new DataFormatter();
            for (int sIndex = 0; sIndex < sheetCount; sIndex++) {
                Sheet sheet = workbook.getSheetAt(sIndex);
                String sheetName = sheet.getSheetName();

                int lastRowNum = sheet.getLastRowNum();
                if (lastRowNum < 0) {
                    processAndUploadSheetData(userId, projectId, sheetName, Collections.emptyList(), Collections.emptyList(), user);
                    continue;
                }

                Row headerRow = sheet.getRow(0);
                if (headerRow == null) {
                    processAndUploadSheetData(userId, projectId, sheetName, Collections.emptyList(), Collections.emptyList(), user);
                    continue;
                }

                List<String> headers = new ArrayList<>();
                short lastCellNum = headerRow.getLastCellNum();
                for (int c = 0; c < lastCellNum; c++) {
                    Cell cell = headerRow.getCell(c);
                    String h = formatter.formatCellValue(cell).trim();
                    if (h.isEmpty()) {
                        h = "Column_" + (c + 1);
                    }
                    headers.add(h);
                }

                List<Map<String, Object>> dataRows = new ArrayList<>();
                for (int r = 1; r <= lastRowNum; r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) continue;
                    Map<String, Object> rowMap = new LinkedHashMap<>();
                    boolean hasValue = false;
                    for (int c = 0; c < headers.size(); c++) {
                        Cell cell = row.getCell(c);
                        String val = formatter.formatCellValue(cell);
                        if (val != null && !val.trim().isEmpty()) {
                            hasValue = true;
                        }
                        rowMap.put(headers.get(c), val == null ? "" : val);
                    }
                    if (hasValue) {
                        dataRows.add(rowMap);
                    }
                }

                processAndUploadSheetData(userId, projectId, sheetName, headers, dataRows, user);
            }
        }
    }

    private void parseAndUploadCsv(InputStream is, String userId, String projectId, Users user, String originalFilename) throws Exception {
        String sheetName = originalFilename;
        if (sheetName.contains(".")) {
            sheetName = sheetName.substring(0, sheetName.lastIndexOf('.'));
        }

        List<String> headers = new ArrayList<>();
        List<Map<String, Object>> dataRows = new ArrayList<>();

        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line = br.readLine();
            if (line == null) {
                processAndUploadSheetData(userId, projectId, sheetName, Collections.emptyList(), Collections.emptyList(), user);
                return;
            }

            List<String> headerList = parseCsvLine(line);
            for (int i = 0; i < headerList.size(); i++) {
                String h = headerList.get(i).trim();
                if (h.isEmpty()) {
                    h = "Column_" + (i + 1);
                }
                headers.add(h);
            }

            while ((line = br.readLine()) != null) {
                List<String> cellValues = parseCsvLine(line);
                Map<String, Object> rowMap = new LinkedHashMap<>();
                boolean hasValue = false;
                for (int i = 0; i < headers.size(); i++) {
                    String val = i < cellValues.size() ? cellValues.get(i) : "";
                    if (!val.trim().isEmpty()) {
                        hasValue = true;
                    }
                    rowMap.put(headers.get(i), val);
                }
                if (hasValue) {
                    dataRows.add(rowMap);
                }
            }
        }

        processAndUploadSheetData(userId, projectId, sheetName, headers, dataRows, user);
    }

    private static List<String> parseCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder curVal = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '\"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '\"') {
                        curVal.append('\"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    curVal.append(ch);
                }
            } else {
                if (ch == '\"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    result.add(curVal.toString());
                    curVal.setLength(0);
                } else {
                    curVal.append(ch);
                }
            }
        }
        result.add(curVal.toString());
        return result;
    }

    private void processAndUploadSheetData(String userId, String projectId, String sheetName, List<String> headers, List<Map<String, Object>> dataRows, Users user) throws Exception {
        Map<String, Object> sheetMap = new LinkedHashMap<>();
        sheetMap.put("subdatasetdata", dataRows);
        sheetMap.put("subdatasetcolumnname", headers);
        sheetMap.put("data", dataRows);
        sheetMap.put("columns", headers);
        sheetMap.put("graphs", Collections.emptyList());
        sheetMap.put("analyses", Collections.emptyList());

        String jsonString = objectMapper.writeValueAsString(sheetMap);
        String s3Key = "datasets/" + userId + "/" + projectId + "/" + UUID.randomUUID().toString() + "_" + sheetName + ".json";
        s3Service.uploadBytes(bucket, s3Key, jsonString.getBytes(StandardCharsets.UTF_8), "application/json");

        Dataset dataset = new Dataset();
        dataset.setOwner(user);
        dataset.setName(sheetName);
        dataset.setProjectId(projectId);
        dataset.setData(s3Key);

        Map<String, Object> meta = new HashMap<>();
        meta.put("columns", headers);
        meta.put("columnTypes", Collections.emptyList());
        meta.put("tableFormat", "xy");
        dataset.setProjectMetadata(objectMapper.writeValueAsString(meta));

        datasetRepository.save(dataset);
    }

    @GetMapping("/image")
    public ResponseEntity<?> getImage(
            @AuthenticationPrincipal String userId,
            @RequestParam("key") String key) {
        try {
            resolveUser(userId);

            if (key == null || key.isBlank()) {
                return ResponseEntity.badRequest().body(Map.of("error", "Key parameter is required"));
            }

            InputStream stream = s3Service.downloadFile(bucket, key);
            String mimeType = "image/png";
            if (key.endsWith(".jpg") || key.endsWith(".jpeg")) {
                mimeType = "image/jpeg";
            } else if (key.endsWith(".svg")) {
                mimeType = "image/svg+xml";
            }

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(mimeType))
                    .body(new InputStreamResource(stream));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to download image " + key + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", e.getMessage()));
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    private Dataset resolveDataset(String id, Users owner) {
        return datasetRepository.findById(id)
                .filter(d -> d.getOwner().getId().equals(owner.getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found or access denied"));
    }

    private Map<String, Object> parseDatasetToMap(Dataset d) throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", d.getId());
        map.put("name", d.getName());
        
        String dataStr = d.getData();
        if (dataStr != null && dataStr.startsWith("datasets/")) {
            map.put("data", dataStr);
        } else {
            if (dataStr != null && !dataStr.isBlank() && (dataStr.startsWith("{") || dataStr.startsWith("["))) {
                map.put("data", objectMapper.readTree(dataStr));
            } else {
                map.put("data", dataStr);
            }
        }
        map.put("project_id", d.getProjectId());
        if (d.getProjectMetadata() != null && !d.getProjectMetadata().isBlank()) {
            map.put("project_metadata", objectMapper.readTree(d.getProjectMetadata()));
        } else {
            map.put("project_metadata", objectMapper.createObjectNode());
        }
        map.put("created_at", d.getCreatedAt().toString());
        map.put("updated_at", d.getUpdatedAt().toString());
        return map;
    }

    private Map<String, Object> parseAnalysisToMap(Analysis a) throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", a.getId());
        map.put("name", a.getName());
        map.put("analysis_type", a.getAnalysisType());
        map.put("source_cols", a.getSourceCols() != null ? objectMapper.readTree(a.getSourceCols()) : null);
        map.put("params", a.getParams() != null ? objectMapper.readTree(a.getParams()) : null);
        map.put("report", a.getReport() != null ? objectMapper.readTree(a.getReport()) : null);
        map.put("graph", a.getGraph() != null ? objectMapper.readTree(a.getGraph()) : null);
        map.put("created_at", a.getCreatedAt().toString());
        map.put("dataset_id", a.getDataset().getId());
        return map;
    }
}
