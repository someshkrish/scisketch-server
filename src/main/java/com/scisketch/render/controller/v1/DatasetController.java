package com.scisketch.render.controller.v1;

import com.scisketch.render.security.apitoken.TokenScope;
import com.scisketch.render.access.AccessControlService;
import com.scisketch.render.access.AccessLevel;
import com.scisketch.render.access.ResourceType;
import com.scisketch.render.modal.*;
import com.scisketch.render.repository.*;
import com.scisketch.render.service.CurrentOrgResolver;
import com.scisketch.render.service.FileService;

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
import org.springframework.transaction.annotation.Transactional;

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
@Transactional
public class DatasetController {

    private static final Logger LOGGER = Logger.getLogger(DatasetController.class.getName());

    private final DatasetRepository datasetRepository;
    private final AnalysisRepository analysisRepository;
    private final UsersRepository usersRepository;
    private final SketchRepository sketchRepository;
    private final GraphRepository graphRepository;
    private final SubDatasetRepository subDatasetRepository;
    private final GraphConfigRepository graphConfigRepository;
    private final GraphStyleOverrideRepository graphStyleOverrideRepository;
    private final GraphFilterRepository graphFilterRepository;
    private final SheetColumnTypeRepository sheetColumnTypeRepository;
    private final FileService fileService;
    private final AccessControlService accessControlService;
    private final CurrentOrgResolver currentOrgResolver;
    private final String bucket;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DatasetController(DatasetRepository datasetRepository,
                             AnalysisRepository analysisRepository,
                             UsersRepository usersRepository,
                             SketchRepository sketchRepository,
                             GraphRepository graphRepository,
                             SubDatasetRepository subDatasetRepository,
                             GraphConfigRepository graphConfigRepository,
                             GraphStyleOverrideRepository graphStyleOverrideRepository,
                             GraphFilterRepository graphFilterRepository,
                             SheetColumnTypeRepository sheetColumnTypeRepository,
                             FileService fileService,
                             AccessControlService accessControlService,
                             CurrentOrgResolver currentOrgResolver,
                             @Value("${s3.bucket:protein-assets}") String bucket) {
        this.datasetRepository = datasetRepository;
        this.analysisRepository = analysisRepository;
        this.usersRepository = usersRepository;
        this.sketchRepository = sketchRepository;
        this.graphRepository = graphRepository;
        this.subDatasetRepository = subDatasetRepository;
        this.graphConfigRepository = graphConfigRepository;
        this.graphStyleOverrideRepository = graphStyleOverrideRepository;
        this.graphFilterRepository = graphFilterRepository;
        this.sheetColumnTypeRepository = sheetColumnTypeRepository;
        this.fileService = fileService;
        this.accessControlService = accessControlService;
        this.currentOrgResolver = currentOrgResolver;
        this.bucket = bucket;
    }

    @TokenScope("dataset:read")
    @GetMapping
    public ResponseEntity<?> listDatasets(@AuthenticationPrincipal String userId) {
        try {
            Users user = resolveUser(userId);
            String orgId = currentOrgResolver.resolve(userId);
            List<Dataset> datasets = orgId == null ? List.of()
                    : datasetRepository.findByOwnerAndOrg_IdOrderByCreatedAtDesc(user, orgId);
            List<Map<String, Object>> response = new ArrayList<>();
            for (Dataset d : datasets) {
                response.add(parseDatasetToMap(d));
            }
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            LOGGER.severe("Failed to list datasets: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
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
            requireProjectAccess(projectId, userId, AccessLevel.EDIT);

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
            List<String> columnTypes = new ArrayList<>();
            String tableFormat = "xy";

            if (metaVal instanceof Map) {
                Map<String, Object> metaMap = (Map<String, Object>) metaVal;
                if (metaMap.containsKey("columns")) {
                    headers = (List<String>) metaMap.get("columns");
                }
                if (metaMap.containsKey("columnTypes")) {
                    columnTypes = (List<String>) metaMap.get("columnTypes");
                }
                if (metaMap.containsKey("tableFormat")) {
                    tableFormat = (String) metaMap.get("tableFormat");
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
            sheetMap.put("columnTypes", columnTypes);
            sheetMap.put("graphs", Collections.emptyList());
            sheetMap.put("analyses", Collections.emptyList());

            String jsonString = objectMapper.writeValueAsString(sheetMap);
            String s3Key = "datasets/" + userId + "/" + projectId + "/" + UUID.randomUUID().toString() + "_" + name + ".json";
            FileAsset file = fileService.upload(bucket, s3Key, jsonString.getBytes(StandardCharsets.UTF_8),
                    "application/json", user, FileCategory.DATASET);

            Dataset dataset = new Dataset();
            dataset.setOwner(user);
            dataset.setOrg(currentOrgResolver.resolveOrgEntity(userId));
            dataset.setName(name);
            dataset.setProjectId(projectId);
            dataset.setFile(file);
            dataset.setTableFormat(tableFormat);

            dataset = datasetRepository.save(dataset);

            if (body.containsKey("project_metadata")) {
                Map<String, Object> metaMap = (Map<String, Object>) body.get("project_metadata");
                if (metaMap.containsKey("columnTypes")) {
                    saveSheetColumnTypes(dataset.getId(), metaMap.get("columnTypes"));
                }
                if (metaMap.containsKey("items")) {
                    List<Map<String, Object>> items = (List<Map<String, Object>>) metaMap.get("items");
                    syncSubdatasetsAndGraphs(dataset, items);
                }
            }

            return ResponseEntity.status(HttpStatus.CREATED).body(parseDatasetToMap(dataset));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to create dataset: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @TokenScope("dataset:read")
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
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @TokenScope("dataset:read")
    @GetMapping("/{id}/columns-metadata")
    public ResponseEntity<?> getColumnsMetadata(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            resolveUser(userId);
            Optional<Dataset> optDataset = datasetRepository.findById(id);
            if (optDataset.isPresent()) {
                Dataset dataset = optDataset.get();
                requireDatasetAccess(dataset, userId, AccessLevel.VIEW);
                return ResponseEntity.ok(getOrDeriveColumnTypes(dataset));
            }

            Optional<SubDataset> optSub = subDatasetRepository.findById(id);
            if (optSub.isPresent()) {
                SubDataset sd = optSub.get();
                requireDatasetAccess(sd.getDataset(), userId, AccessLevel.VIEW);

                List<SheetColumnType> scts = sheetColumnTypeRepository.findBySheetId(sd.getId());
                List<Map<String, Object>> columnTypes = new ArrayList<>();
                for (SheetColumnType sct : scts) {
                    Map<String, Object> ctMap = new LinkedHashMap<>();
                    ctMap.put("name", sct.getColumnName());
                    ctMap.put("type", sct.getColumnType());
                    columnTypes.add(ctMap);
                }

                if (columnTypes.isEmpty()) {
                    List<String> subCols = new ArrayList<>();
                    List<Map<String, Object>> subRows = new ArrayList<>();
                    try {
                        if (sd.getFile() != null) {
                            try (InputStream is = fileService.download(sd.getFile().getId())) {
                                JsonNode s3Node = objectMapper.readTree(is);
                                if (s3Node.has("columns")) {
                                    for (JsonNode node : s3Node.get("columns")) {
                                        subCols.add(node.asText());
                                    }
                                }
                                if (s3Node.has("rows")) {
                                    for (JsonNode node : s3Node.get("rows")) {
                                        subRows.add(objectMapper.convertValue(node, Map.class));
                                    }
                                }
                            }
                        }
                    } catch (Exception e) {
                        // ignore
                    }
                    columnTypes = detectColumnTypes(subCols, subRows);
                    for (Map<String, Object> map : columnTypes) {
                        SheetColumnType sct = new SheetColumnType();
                        sct.setSheetId(sd.getId());
                        sct.setColumnName(map.get("name").toString());
                        sct.setColumnType(map.get("type").toString());
                        sheetColumnTypeRepository.save(sct);
                    }
                }
                return ResponseEntity.ok(columnTypes);
            }

            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Dataset/SubDataset not found"));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get columns-metadata for " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> updateDataset(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        try {
            Users user = resolveUser(userId);
            Dataset dataset = resolveDatasetForAccess(id, userId, AccessLevel.EDIT);

            if (body.containsKey("name")) {
                dataset.setName((String) body.get("name"));
            }
            if (body.containsKey("project_id")) {
                dataset.setProjectId((String) body.get("project_id"));
            }
            if (body.containsKey("project_metadata")) {
                Map<String, Object> metaMap = (Map<String, Object>) body.get("project_metadata");
                if (metaMap.containsKey("tableFormat")) {
                    dataset.setTableFormat((String) metaMap.get("tableFormat"));
                }
            }
            if (body.containsKey("data")) {
                Object dataVal = body.get("data");
                List<Map<String, Object>> dataRows = new ArrayList<>();
                if (dataVal instanceof List) {
                    dataRows = (List<Map<String, Object>>) dataVal;
                }

                List<String> headers = new ArrayList<>();
                List<String> columnTypes = new ArrayList<>();

                if (body.containsKey("project_metadata")) {
                    Map<String, Object> metaMap = (Map<String, Object>) body.get("project_metadata");
                    if (metaMap.containsKey("columns")) {
                        headers = (List<String>) metaMap.get("columns");
                    }
                    if (metaMap.containsKey("columnTypes")) {
                        columnTypes = (List<String>) metaMap.get("columnTypes");
                    }
                } else if (dataset.getFile() != null) {
                    try (InputStream is = fileService.download(dataset.getFile().getId())) {
                        JsonNode s3Node = objectMapper.readTree(is);
                        if (s3Node.has("columns")) {
                            for (JsonNode node : s3Node.get("columns")) {
                                headers.add(node.asText());
                            }
                        }
                        if (s3Node.has("columnTypes")) {
                            for (JsonNode node : s3Node.get("columnTypes")) {
                                columnTypes.add(node.asText());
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
                sheetMap.put("columnTypes", columnTypes);
                sheetMap.put("graphs", Collections.emptyList());
                sheetMap.put("analyses", Collections.emptyList());

                String jsonString = objectMapper.writeValueAsString(sheetMap);
                byte[] jsonBytes = jsonString.getBytes(StandardCharsets.UTF_8);
                if (dataset.getFile() == null) {
                    String s3Key = "datasets/" + userId + "/" + dataset.getProjectId() + "/" + UUID.randomUUID().toString() + "_" + dataset.getName() + ".json";
                    dataset.setFile(fileService.upload(bucket, s3Key, jsonBytes, "application/json", user, FileCategory.DATASET));
                } else {
                    fileService.update(dataset.getFile().getId(), jsonBytes, "application/json");
                }
            }

            dataset = datasetRepository.save(dataset);

            if (body.containsKey("project_metadata")) {
                Map<String, Object> metaMap = (Map<String, Object>) body.get("project_metadata");
                if (metaMap.containsKey("columnTypes")) {
                    saveSheetColumnTypes(dataset.getId(), metaMap.get("columnTypes"));
                }
                if (metaMap.containsKey("items")) {
                    List<Map<String, Object>> items = (List<Map<String, Object>>) metaMap.get("items");
                    syncSubdatasetsAndGraphs(dataset, items);
                }
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("id", dataset.getId());
            response.put("name", dataset.getName());
            response.put("project_id", dataset.getProjectId());
            response.put("updated_at", dataset.getUpdatedAt().toString());

            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to update dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteDataset(
            @AuthenticationPrincipal String userId,
            @PathVariable String id) {
        try {
            resolveUser(userId);
            Dataset dataset = resolveDatasetForAccess(id, userId, AccessLevel.EDIT);
            datasetRepository.delete(dataset);
            return ResponseEntity.noContent().build();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete dataset " + id + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @TokenScope("dataset:read")
    @GetMapping("/project/{projectId}")
    public ResponseEntity<?> getProjectDatasets(
            @AuthenticationPrincipal String userId,
            @PathVariable String projectId) {
        try {
            resolveUser(userId);
            requireProjectAccess(projectId, userId, AccessLevel.VIEW);

            String workspaceName = "Graph Workspace";
            Optional<Sketch> sketchOpt = sketchRepository.findById(projectId);
            if (sketchOpt.isPresent()) {
                workspaceName = sketchOpt.get().getName();
            }

            List<Dataset> datasets = datasetRepository.findByProjectIdOrderByCreatedAtDesc(projectId);
            datasets.sort(Comparator.comparing(Dataset::getCreatedAt));

            List<Map<String, Object>> sheetsList = new ArrayList<>();
            for (Dataset d : datasets) {
                Map<String, Object> sheetMap = new LinkedHashMap<>();
                sheetMap.put("id", d.getId());
                sheetMap.put("name", d.getName());
                sheetMap.put("fileId", d.getFile() != null ? d.getFile().getId() : null);
                sheetMap.put("project_id", d.getProjectId());

                List<String> columns = new ArrayList<>();
                String tableFormat = d.getTableFormat() != null ? d.getTableFormat() : "xy";

                try {
                    if (d.getFile() != null) {
                        try (InputStream is = fileService.download(d.getFile().getId())) {
                            JsonNode s3Node = objectMapper.readTree(is);
                            if (s3Node.has("columns")) {
                                for (JsonNode node : s3Node.get("columns")) {
                                    columns.add(node.asText());
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    // ignore
                }

                Map<String, Object> metaMap = new LinkedHashMap<>();
                metaMap.put("columns", columns);
                metaMap.put("columnTypes", getOrDeriveColumnTypes(d));
                metaMap.put("tableFormat", tableFormat);
                sheetMap.put("project_metadata", metaMap);

                sheetsList.add(sheetMap);
            }

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("workspaceName", workspaceName);
            response.put("sheetsCount", sheetsList.size());
            long graphCount = graphRepository.countByDatasetProjectId(projectId);
            response.put("graphCount", graphCount);
            response.put("sheets", sheetsList);

            return ResponseEntity.ok(response);
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to get project datasets: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @PostMapping("/{id}/analyses")
    public ResponseEntity<?> createAnalysis(
            @AuthenticationPrincipal String userId,
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {
        try {
            resolveUser(userId);
            Dataset dataset = resolveDatasetForAccess(id, userId, AccessLevel.EDIT);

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
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @TokenScope("dataset:read")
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
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @DeleteMapping("/{datasetId}/analyses/{analysisId}")
    public ResponseEntity<?> deleteAnalysis(
            @AuthenticationPrincipal String userId,
            @PathVariable String datasetId,
            @PathVariable String analysisId) {
        try {
            resolveUser(userId);
            Dataset dataset = resolveDatasetForAccess(datasetId, userId, AccessLevel.EDIT);

            Analysis analysis = analysisRepository.findById(analysisId)
                    .filter(a -> a.getDataset().getId().equals(dataset.getId()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis not found"));

            analysisRepository.delete(analysis);
            return ResponseEntity.noContent().build();
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to delete analysis " + analysisId + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    @PostMapping("/upload")
    public ResponseEntity<?> uploadFile(
            @AuthenticationPrincipal String userId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "project_id", required = false) String projectId) {
        try {
            Users user = resolveUser(userId);
            requireProjectAccess(projectId, userId, AccessLevel.EDIT);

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
                FileAsset uploaded = fileService.upload(bucket, s3Key, data, file.getContentType(), user, FileCategory.UPLOAD);

                return ResponseEntity.ok(Map.of(
                        "fileId", uploaded.getId(),
                        "filename", filename
                ));
            }
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to upload dataset file: " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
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
        List<Map<String, Object>> detectedTypes = detectColumnTypes(headers, dataRows);
        sheetMap.put("columnTypes", detectedTypes);
        sheetMap.put("graphs", Collections.emptyList());
        sheetMap.put("analyses", Collections.emptyList());

        String jsonString = objectMapper.writeValueAsString(sheetMap);
        String s3Key = "datasets/" + userId + "/" + projectId + "/" + UUID.randomUUID().toString() + "_" + sheetName + ".json";
        FileAsset file = fileService.upload(bucket, s3Key, jsonString.getBytes(StandardCharsets.UTF_8),
                "application/json", user, FileCategory.DATASET);

        Dataset dataset = new Dataset();
        dataset.setOwner(user);
        dataset.setOrg(currentOrgResolver.resolveOrgEntity(userId));
        dataset.setName(sheetName);
        dataset.setProjectId(projectId);
        dataset.setFile(file);
        dataset.setTableFormat("xy");

        dataset = datasetRepository.save(dataset);

        for (Map<String, Object> map : detectedTypes) {
            SheetColumnType sct = new SheetColumnType();
            sct.setSheetId(dataset.getId());
            sct.setColumnName(map.get("name").toString());
            sct.setColumnType(map.get("type").toString());
            sheetColumnTypeRepository.save(sct);
        }
    }

    @GetMapping("/image")
    public ResponseEntity<?> getImage(
            @AuthenticationPrincipal String userId,
            @RequestParam("fileId") String fileId) {
        try {
            resolveUser(userId);

            FileAsset file = fileService.requireOwned(fileId, userId);
            InputStream stream = fileService.download(fileId);
            String mimeType = file.getContentType() != null ? file.getContentType() : "image/png";

            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(mimeType))
                    .body(new InputStreamResource(stream));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.severe("Failed to download image " + fileId + ": " + e.getMessage());
            return ResponseEntity.internalServerError().body(Map.of("error", "Something went wrong on our side. Please try again."));
        }
    }

    private void syncSubdatasetsAndGraphs(Dataset dataset, List<Map<String, Object>> items) {
        if (items == null) return;
        List<String> activeGraphIds = new ArrayList<>();
        List<String> activeSubdatasetNames = new ArrayList<>();

        for (Map<String, Object> item : items) {
            // An item that carries "subdatasetId" addresses that exact sub-sheet; the name is
            // then just its current label and is never used to find (or re-create) it.
            SubDataset byId = null;
            String requestedSubId = (String) item.get("subdatasetId");
            if (requestedSubId != null && !requestedSubId.isBlank()) {
                byId = subDatasetRepository.findById(requestedSubId)
                        .filter(sd -> sd.getDataset() != null && sd.getDataset().getId().equals(dataset.getId()))
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sub-sheet not found"));
            }
            String subdatasetName = byId != null ? byId.getName() : (String) item.get("subdatasetname");
            if (subdatasetName == null) {
                subdatasetName = (String) item.get("name");
            }
            if (subdatasetName == null) continue;

            Boolean isInternal = byId != null ? Boolean.TRUE : (Boolean) item.get("isInternal");
            if (isInternal == null) {
                String nameLower = subdatasetName.toLowerCase();
                isInternal = nameLower.contains("subdata");
            }

            if (isInternal) {
                activeSubdatasetNames.add(subdatasetName);

                SubDataset subDataset = byId != null ? byId
                        : subDatasetRepository.findByDatasetIdAndName(dataset.getId(), subdatasetName).orElse(null);
                if (subDataset == null) {
                    subDataset = new SubDataset();
                    subDataset.setDataset(dataset);
                    subDataset.setOrg(dataset.getOrg());
                    subDataset.setName(subdatasetName);
                    subDataset.setTableFormat((String) item.get("tableFormat"));
                    subDataset.setInternal(true);
                }

                Map<String, Object> subDataMap = new LinkedHashMap<>();
                subDataMap.put("columns", item.get("subdatasetcolumnname"));
                subDataMap.put("rows", item.get("subdatasetdata"));
                subDataMap.put("tableFormat", item.get("tableFormat"));
                try {
                    byte[] subJsonBytes = objectMapper.writeValueAsString(subDataMap).getBytes(StandardCharsets.UTF_8);
                    if (subDataset.getFile() == null) {
                        String uuid = UUID.randomUUID().toString();
                        String s3Key = "sub_datasets/sub_" + uuid + ".json";
                        subDataset.setFile(fileService.upload(bucket, s3Key, subJsonBytes, "application/json", dataset.getOwner(), FileCategory.DATASET));
                    } else {
                        fileService.update(subDataset.getFile().getId(), subJsonBytes, "application/json");
                    }
                } catch (Exception e) {
                    LOGGER.warning("Failed to upload subdataset S3 bytes: " + e.getMessage());
                }

                subDataset = subDatasetRepository.save(subDataset);

            // Inherit column types from parent dataset
            List<Map<String, Object>> parentColTypesList = getOrDeriveColumnTypes(dataset);
            List<String> subCols = (List<String>) item.get("subdatasetcolumnname");
            if (subCols != null) {
                sheetColumnTypeRepository.deleteBySheetId(subDataset.getId());
                for (String colName : subCols) {
                    String matchedType = "category"; // default
                    for (Map<String, Object> pct : parentColTypesList) {
                        if (pct.get("name") != null && pct.get("name").toString().equals(colName) && pct.get("type") != null) {
                            matchedType = pct.get("type").toString();
                            break;
                        }
                    }
                    SheetColumnType sct = new SheetColumnType();
                    sct.setSheetId(subDataset.getId());
                    sct.setColumnName(colName);
                    sct.setColumnType(matchedType);
                    sheetColumnTypeRepository.save(sct);
                }
            }

            List<Map<String, Object>> graphsVal = (List<Map<String, Object>>) item.get("graphs");
                if (graphsVal != null) {
                    for (Map<String, Object> gMap : graphsVal) {
                        String graphId = (String) gMap.get("id");
                        if (graphId == null) continue;
                        activeGraphIds.add(graphId);

                        Graph graph = graphRepository.findById(graphId).orElse(null);
                        if (graph == null) {
                            // One sub-sheet per graph: a new graph must never attach to a sub-sheet
                            // another graph already owns (the two would silently share/overwrite it).
                            final String subId = subDataset.getId();
                            boolean owned = graphRepository.findByDatasetId(dataset.getId()).stream()
                                    .anyMatch(g -> g.getSubDataset() != null && g.getSubDataset().getId().equals(subId));
                            if (owned) {
                                throw new ResponseStatusException(HttpStatus.CONFLICT,
                                        "Sub-sheet '" + subdatasetName + "' already belongs to another graph");
                            }
                            graph = new Graph();
                            graph.setId(graphId);
                            graph.setDataset(dataset);
                            graph.setOrg(dataset.getOrg());
                        }
                        graph.setSubDataset(subDataset);
                        graph.setName((String) gMap.get("name"));
                        graph.setType((String) gMap.get("type"));
                        graph.setImageFile(fileService.resolveGraphImageReference(
                                (String) gMap.get("image"), bucket, dataset.getOwner()));

                        graph = graphRepository.save(graph);

                        Map<String, Object> configVal = (Map<String, Object>) gMap.get("config");
                        if (configVal != null) {
                            GraphConfig config = graph.getConfig();
                            if (config == null) {
                                config = new GraphConfig();
                                config.setGraph(graph);
                            }
                            config.setxAxis((String) configVal.get("xAxis"));

                            Object yAxesObj = configVal.get("yAxes");
                            if (yAxesObj instanceof List) {
                                try {
                                    config.setyAxes(objectMapper.writeValueAsString(yAxesObj));
                                } catch (Exception e) {
                                    config.setyAxes("[]");
                                }
                            } else {
                                String yAxis = (String) configVal.get("yAxis");
                                if (yAxis != null && !yAxis.isBlank()) {
                                    config.setyAxes("[\"" + yAxis + "\"]");
                                } else {
                                    config.setyAxes("[]");
                                }
                            }

                            config.setGrouping((String) configVal.get("grouping"));
                            config.setCategory((String) configVal.get("category"));
                            config.setValue((String) configVal.get("value"));
                            config.setDataLayout((String) configVal.get("dataLayout"));

                            Object styleObj = gMap.get("styleOverrides");
                            if (styleObj != null) {
                                saveOrUpdateStyleOverride(config, styleObj);
                            }

                            graphConfigRepository.save(config);
                        }

                        // Sync filters using JPA cascades
                        graph.getFilters().clear();
                        List<Map<String, Object>> filtersVal = (List<Map<String, Object>>) gMap.get("filters");
                        if (filtersVal != null) {
                            for (Map<String, Object> fMap : filtersVal) {
                                String col = (String) fMap.get("column");
                                List<String> selectedVals = (List<String>) fMap.get("selectedValues");
                                if (col == null || selectedVals == null) continue;

                                GraphFilter gf = new GraphFilter();
                                gf.setGraph(graph);
                                gf.setColumnName(col);
                                gf.setOperator("IN");
                                try {
                                    gf.setFilterValue(objectMapper.writeValueAsString(selectedVals));
                                } catch (Exception e) {
                                    gf.setFilterValue("[]");
                                }
                                graph.getFilters().add(gf);
                            }
                        }
                        graphRepository.save(graph);
                    }
                }
            }
        }

        // Graphs are deleted only through DELETE /graphs/{id}. This payload is whatever the
        // client currently has in memory (stale after a reload), so treating "absent from the
        // payload" as "deleted" silently destroyed sibling graphs.
        List<Graph> dbGraphs = graphRepository.findByDatasetId(dataset.getId());
        Set<String> subDatasetIdsInUse = new HashSet<>();
        for (Graph dg : dbGraphs) {
            if (dg.getSubDataset() != null) {
                subDatasetIdsInUse.add(dg.getSubDataset().getId());
            }
        }

        // Delete orphaned subdatasets, but never one a persisted graph still depends on
        List<SubDataset> dbSubs = subDatasetRepository.findByDatasetId(dataset.getId());
        for (SubDataset ds : dbSubs) {
            if (!activeSubdatasetNames.contains(ds.getName()) && !subDatasetIdsInUse.contains(ds.getId())) {
                subDatasetRepository.delete(ds);
            }
        }
    }

    private Users resolveUser(String userId) {
        return usersRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
    }

    /** A dataset is content inside a shared Sketch (a Graph-type project), not a peer
     * resource of its own -- access is governed by the project's sharing, exactly like
     * a slide/shape is governed by its illustration's sharing, not by who happens to have
     * created the dataset row. Falls back to strict ownership only for the (should-not-
     * normally-happen) case of a dataset never associated with any project. */
    private void requireDatasetAccess(Dataset dataset, String userId, AccessLevel minLevel) {
        String projectId = dataset.getProjectId();
        if (projectId != null && !projectId.isBlank()) {
            accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, minLevel);
            return;
        }
        if (!dataset.getOwner().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
    }

    private void requireProjectAccess(String projectId, String userId, AccessLevel minLevel) {
        // A blank id would otherwise reach the S3 key ("datasets/<user>//...") and fail as a 500, or create
        // an orphan dataset with no project, so reject it up front as a client error.
        if (projectId == null || projectId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "project_id is required");
        }
        accessControlService.requireAccess(ResourceType.SKETCH, projectId, userId, minLevel);
    }

    private Dataset resolveDataset(String id, Users owner) {
        Dataset dataset = datasetRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found or access denied"));
        requireDatasetAccess(dataset, owner.getId(), AccessLevel.VIEW);
        return dataset;
    }

    private Dataset resolveDatasetForAccess(String id, String userId, AccessLevel minLevel) {
        Dataset dataset = datasetRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found or access denied"));
        requireDatasetAccess(dataset, userId, minLevel);
        return dataset;
    }

    private Map<String, Object> parseDatasetToMap(Dataset d) throws Exception {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", d.getId());
        map.put("name", d.getName());
        map.put("data", d.getFile() != null ? d.getFile().getId() : null);
        map.put("project_id", d.getProjectId());

        List<String> columns = new ArrayList<>();
        String tableFormat = d.getTableFormat() != null ? d.getTableFormat() : "xy";

        try {
            if (d.getFile() != null) {
                try (InputStream is = fileService.download(d.getFile().getId())) {
                    JsonNode s3Node = objectMapper.readTree(is);
                    if (s3Node.has("columns")) {
                        for (JsonNode node : s3Node.get("columns")) {
                            columns.add(node.asText());
                        }
                    }
                }
            }
        } catch (Exception e) {
            // ignore
        }

        Map<String, Object> metaMap = new LinkedHashMap<>();
        metaMap.put("columns", columns);
        
        metaMap.put("columnTypes", getOrDeriveColumnTypes(d));
        metaMap.put("tableFormat", tableFormat);
        metaMap.put("items", buildItemsList(d));
        map.put("project_metadata", metaMap);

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

    private void saveSheetColumnTypes(String sheetId, Object columnTypesVal) {
        if (columnTypesVal instanceof List) {
            sheetColumnTypeRepository.deleteBySheetId(sheetId);
            List<?> list = (List<?>) columnTypesVal;
            for (Object obj : list) {
                if (obj instanceof Map) {
                    Map<?, ?> map = (Map<?, ?>) obj;
                    Object name = map.get("name");
                    Object type = map.get("type");
                    if (name != null && type != null) {
                        SheetColumnType sct = new SheetColumnType();
                        sct.setSheetId(sheetId);
                        sct.setColumnName(name.toString());
                        sct.setColumnType(type.toString());
                        sheetColumnTypeRepository.save(sct);
                    }
                }
            }
        }
    }

    private List<Map<String, Object>> detectColumnTypes(List<String> headers, List<Map<String, Object>> dataRows) {
        List<Map<String, Object>> columnTypes = new ArrayList<>();
        if (headers == null) return columnTypes;
        for (String col : headers) {
            int totalCount = 0;
            int numCount = 0;
            int limit = Math.min(100, dataRows.size());
            for (int i = 0; i < limit; i++) {
                Map<String, Object> row = dataRows.get(i);
                Object valObj = row.get(col);
                if (valObj != null) {
                    String valStr = valObj.toString().trim();
                    if (!valStr.isEmpty()) {
                        totalCount++;
                        try {
                            Double.parseDouble(valStr);
                            numCount++;
                        } catch (NumberFormatException e) {
                            // not a number
                        }
                    }
                }
            }
            String type = "category";
            if (totalCount > 0) {
                double ratio = (double) numCount / totalCount;
                if (ratio > 0.8) {
                    type = "continuous";
                }
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("name", col);
            map.put("type", type);
            columnTypes.add(map);
        }
        return columnTypes;
    }

    private List<Map<String, Object>> getOrDeriveColumnTypes(Dataset d) {
        List<Map<String, Object>> columnTypes = new ArrayList<>();
        List<SheetColumnType> scts = sheetColumnTypeRepository.findBySheetId(d.getId());
        for (SheetColumnType sct : scts) {
            Map<String, Object> ctMap = new LinkedHashMap<>();
            ctMap.put("name", sct.getColumnName());
            ctMap.put("type", sct.getColumnType());
            columnTypes.add(ctMap);
        }
        if (!columnTypes.isEmpty()) {
            return columnTypes;
        }

        try {
            if (d.getFile() != null) {
                try (InputStream is = fileService.download(d.getFile().getId())) {
                    JsonNode s3Node = objectMapper.readTree(is);
                    List<String> columns = new ArrayList<>();
                    if (s3Node.has("columns")) {
                        for (JsonNode node : s3Node.get("columns")) {
                            columns.add(node.asText());
                        }
                    }
                    if (s3Node.has("columnTypes")) {
                        for (JsonNode node : s3Node.get("columnTypes")) {
                            if (node.isObject() && node.has("name") && node.has("type")) {
                                Map<String, Object> ctMap = new LinkedHashMap<>();
                                ctMap.put("name", node.get("name").asText());
                                ctMap.put("type", node.get("type").asText());
                                columnTypes.add(ctMap);
                            }
                        }
                    }
                    if (!columnTypes.isEmpty()) {
                        for (Map<String, Object> map : columnTypes) {
                            SheetColumnType sct = new SheetColumnType();
                            sct.setSheetId(d.getId());
                            sct.setColumnName(map.get("name").toString());
                            sct.setColumnType(map.get("type").toString());
                            sheetColumnTypeRepository.save(sct);
                        }
                        return columnTypes;
                    }

                    List<Map<String, Object>> dataRows = new ArrayList<>();
                    JsonNode dataNode = s3Node.has("data") ? s3Node.get("data") : s3Node.get("subdatasetdata");
                    if (dataNode != null && dataNode.isArray()) {
                        for (JsonNode rowNode : dataNode) {
                            dataRows.add(objectMapper.convertValue(rowNode, Map.class));
                        }
                    }
                    columnTypes = detectColumnTypes(columns, dataRows);
                    for (Map<String, Object> map : columnTypes) {
                        SheetColumnType sct = new SheetColumnType();
                        sct.setSheetId(d.getId());
                        sct.setColumnName(map.get("name").toString());
                        sct.setColumnType(map.get("type").toString());
                        sheetColumnTypeRepository.save(sct);
                    }
                }
            }
        } catch (Exception e) {
            // ignore
        }
        return columnTypes;
    }

    private List<Map<String, Object>> buildItemsList(Dataset dataset) {
        List<Map<String, Object>> items = new ArrayList<>();
        List<SubDataset> subDatasets = subDatasetRepository.findByDatasetId(dataset.getId());
        for (SubDataset sd : subDatasets) {
            Map<String, Object> itemMap = new LinkedHashMap<>();
            itemMap.put("id", sd.getId());
            itemMap.put("subdatasetname", sd.getName());
            itemMap.put("tableFormat", sd.getTableFormat());
            itemMap.put("isInternal", sd.isInternal());

            List<String> subCols = new ArrayList<>();
            List<Map<String, Object>> subRows = new ArrayList<>();
            try {
                if (sd.getFile() != null) {
                    try (InputStream is = fileService.download(sd.getFile().getId())) {
                        JsonNode s3Node = objectMapper.readTree(is);
                        if (s3Node.has("columns")) {
                            for (JsonNode node : s3Node.get("columns")) {
                                subCols.add(node.asText());
                            }
                        }
                        if (s3Node.has("rows")) {
                            for (JsonNode node : s3Node.get("rows")) {
                                subRows.add(objectMapper.convertValue(node, Map.class));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // ignore
            }
            itemMap.put("subdatasetcolumnname", subCols);
            itemMap.put("subdatasetdata", subRows);

            // Get columnTypes from database
            List<SheetColumnType> scts = sheetColumnTypeRepository.findBySheetId(sd.getId());
            List<Map<String, Object>> columnTypes = new ArrayList<>();
            for (SheetColumnType sct : scts) {
                Map<String, Object> ctMap = new LinkedHashMap<>();
                ctMap.put("name", sct.getColumnName());
                ctMap.put("type", sct.getColumnType());
                columnTypes.add(ctMap);
            }
            itemMap.put("columnTypes", columnTypes);

            // Get graphs for this subsheet
            List<Graph> graphs = graphRepository.findByDatasetId(dataset.getId());
            List<Map<String, Object>> graphsList = new ArrayList<>();
            for (Graph g : graphs) {
                if (g.getSubDataset() != null && g.getSubDataset().getId().equals(sd.getId())) {
                    Map<String, Object> gMap = new LinkedHashMap<>();
                    gMap.put("id", g.getId());
                    gMap.put("name", g.getName());
                    gMap.put("type", g.getType());
                    gMap.put("image", g.getImageFile() != null ? g.getImageFile().getId() : null);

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
                    gMap.put("filters", filtersList);
                    
                    GraphConfig config = g.getConfig();
                    if (config != null) {
                        Map<String, Object> configMap = new LinkedHashMap<>();
                        configMap.put("xAxis", config.getxAxis());
                        configMap.put("yAxes", parseJsonArray(config.getyAxes()));
                        configMap.put("grouping", config.getGrouping());
                        configMap.put("category", config.getCategory());
                        configMap.put("value", config.getValue());
                        configMap.put("dataLayout", config.getDataLayout());
                        gMap.put("config", configMap);
                    }
                    graphsList.add(gMap);
                }
            }
            itemMap.put("graphs", graphsList);
            itemMap.put("analyses", Collections.emptyList());

            items.add(itemMap);
        }
        return items;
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
