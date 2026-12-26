package com.kgbuilder.workflow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.kgbuilder.agent.AgentTraceCallback;
import com.kgbuilder.agent.ExtractionAgent;
import com.kgbuilder.agent.QualityCriticAgent;
import com.kgbuilder.agent.SchemaDiscoveryAgent;
import com.kgbuilder.common.BizException;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.document.DocumentService;
import com.kgbuilder.model.dto.ExtractionProfileDto;
import com.kgbuilder.model.dto.GraphDataDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.dto.SourceLocatorDto;
import com.kgbuilder.model.entity.KgDocument;
import com.kgbuilder.model.entity.KgDocumentChunk;
import com.kgbuilder.model.entity.KgExtractionRecord;
import com.kgbuilder.model.entity.KgProject;
import com.kgbuilder.model.entity.KgWorkflowRun;
import com.kgbuilder.model.mapper.KgDocumentChunkMapper;
import com.kgbuilder.model.mapper.KgExtractionRecordMapper;
import com.kgbuilder.model.mapper.KgProjectMapper;
import com.kgbuilder.model.mapper.KgWorkflowRunMapper;
import com.kgbuilder.quality.QualityValidationService;
import com.kgbuilder.store.graph.GraphStore;
import com.kgbuilder.store.graph.GraphStoreRouter;
import com.kgbuilder.store.graph.Neo4jBoltGraphStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * 双断点 HITL 知识图谱构建工作流状态机核心服务。
 * 状态流转：DRAFT -> ANALYZING_SCHEMA -> WAITING_SCHEMA_APPROVAL -> EXTRACTING_DATA -> WAITING_DATA_REVIEW -> IMPORTING -> COMPLETED
 */
@Service
public class WorkflowService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowService.class);
    private static final TypeReference<List<Long>> LIST_LONG_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<Map<String, Object>>> LIST_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> LIST_STR_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<SourceLocatorDto>> LIST_LOC_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ProjectService projectService;
    private final DocumentService documentService;
    private final SchemaDiscoveryAgent schemaDiscoveryAgent;
    private final ExtractionAgent extractionAgent;
    private final QualityCriticAgent qualityCriticAgent;
    private final QualityValidationService qualityValidationService;
    private final GraphStoreRouter graphStoreRouter;
    private final RunEventBus eventBus;
    private final KgProjectMapper projectMapper;
    private final KgWorkflowRunMapper runMapper;
    private final KgExtractionRecordMapper recordMapper;
    private final KgDocumentChunkMapper chunkMapper;
    private final Executor workflowExecutor;

    public WorkflowService(
            ProjectService projectService,
            DocumentService documentService,
            SchemaDiscoveryAgent schemaDiscoveryAgent,
            ExtractionAgent extractionAgent,
            QualityCriticAgent qualityCriticAgent,
            QualityValidationService qualityValidationService,
            GraphStoreRouter graphStoreRouter,
            RunEventBus eventBus,
            KgProjectMapper projectMapper,
            KgWorkflowRunMapper runMapper,
            KgExtractionRecordMapper recordMapper,
            KgDocumentChunkMapper chunkMapper,
            @Qualifier("kgWorkflowExecutor") Executor workflowExecutor
    ) {
        this.projectService = projectService;
        this.documentService = documentService;
        this.schemaDiscoveryAgent = schemaDiscoveryAgent;
        this.extractionAgent = extractionAgent;
        this.qualityCriticAgent = qualityCriticAgent;
        this.qualityValidationService = qualityValidationService;
        this.graphStoreRouter = graphStoreRouter;
        this.eventBus = eventBus;
        this.projectMapper = projectMapper;
        this.runMapper = runMapper;
        this.recordMapper = recordMapper;
        this.chunkMapper = chunkMapper;
        this.workflowExecutor = workflowExecutor;
    }

    public List<Map<String, Object>> listProjectRuns(Long projectId) {
        projectService.getProjectOrThrow(projectId);
        List<KgWorkflowRun> runs = runMapper.selectList(
                new LambdaQueryWrapper<KgWorkflowRun>()
                        .eq(KgWorkflowRun::getProjectId, projectId)
                        .orderByDesc(KgWorkflowRun::getCreatedAt)
        );
        return runs.stream().map(this::toRunSummaryVo).toList();
    }

    public Map<String, Object> startRun(Long projectId, List<Long> documentIds, String userGoal) {
        projectService.getProjectOrThrow(projectId);
        List<KgDocument> docs = documentService.getProjectDocuments(projectId, documentIds);
        if (docs.isEmpty()) {
            throw BizException.badRequest("当前项目没有可用文档，请先上传文档或一键加载演示样例");
        }
        List<Long> selectedIds = docs.stream().map(KgDocument::getId).toList();

        String runId = "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        OffsetDateTime now = OffsetDateTime.now();

        KgWorkflowRun run = new KgWorkflowRun();
        run.setRunId(runId);
        run.setProjectId(projectId);
        run.setStatus("ANALYZING_SCHEMA");
        run.setCurrentStage("SCHEMA_DISCOVERY");
        run.setProgress(10);
        run.setDocumentIdsJson(JsonUtils.toJson(selectedIds));
        run.setSchemaDraftJson("{}");
        run.setSchemaDraftVersion(0);
        run.setSchemaValidatedVersion(0);
        run.setSchemaWarningsJson("[]");
        run.setSchemaApplyMode("MERGE");
        run.setPreviewVersion(0);
        run.setValidatedPreviewVersion(0);
        run.setImportIdempotencyKey("");
        run.setImportSummaryJson("{}");
        run.setCheckpointJson(JsonUtils.toJson(Map.of("userGoal", userGoal == null ? "" : userGoal)));
        run.setErrorMessage("");
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        runMapper.insert(run);

        eventBus.publishEvent(runId, "STAGE_CHANGED", Map.of(
                "runId", runId,
                "status", "ANALYZING_SCHEMA",
                "currentStage", "SCHEMA_DISCOVERY",
                "progress", 10,
                "message", "任务已启动，SchemaDiscoveryAgent 正在分析文档并生成本体草稿"
        ));

        workflowExecutor.execute(() -> executeSchemaDiscovery(runId, projectId, selectedIds, userGoal));
        return toRunSummaryVo(run);
    }

    private void executeSchemaDiscovery(String runId, Long projectId, List<Long> docIds, String userGoal) {
        try {
            List<KgDocument> docs = documentService.getProjectDocuments(projectId, docIds);
            AgentTraceCallback trace = (agent, stage, type, title, detail) ->
                    eventBus.recordTrace(runId, agent, stage, type, title, detail);

            SchemaDiscoveryAgent.SchemaDiscoveryResult result = schemaDiscoveryAgent.discover(docs, userGoal, trace);

            KgWorkflowRun run = requireRun(runId);
            run.setSchemaDraftJson(JsonUtils.toJson(result.schema()));
            run.setSchemaDraftVersion(1);
            run.setSchemaValidatedVersion(0);
            run.setSchemaWarningsJson(JsonUtils.toJson(result.warnings()));
            run.setStatus("WAITING_SCHEMA_APPROVAL");
            run.setCurrentStage("SCHEMA_APPROVAL");
            run.setProgress(35);
            run.setCheckpointJson(JsonUtils.toJson(Map.of(
                    "checkpoint", "SCHEMA_APPROVAL",
                    "entityTypeCount", result.schema().getEntityTypes().size(),
                    "relationTypeCount", result.schema().getRelationTypes().size(),
                    "warningCount", result.warnings().size()
            )));
            run.setUpdatedAt(OffsetDateTime.now());
            runMapper.updateById(run);

            eventBus.publishEvent(runId, "STAGE_CHANGED", Map.of(
                    "runId", runId,
                    "status", "WAITING_SCHEMA_APPROVAL",
                    "currentStage", "SCHEMA_APPROVAL",
                    "progress", 35,
                    "message", "已到达断点 1：请审阅并确认 Schema 草稿后发布"
            ));
            eventBus.publishEvent(runId, "CHECKPOINT_PAUSED", Map.of(
                    "runId", runId,
                    "checkpoint", "SCHEMA_APPROVAL",
                    "status", "WAITING_SCHEMA_APPROVAL",
                    "summary", Map.of(
                            "entityTypeCount", result.schema().getEntityTypes().size(),
                            "relationTypeCount", result.schema().getRelationTypes().size(),
                            "warningCount", result.warnings().size()
                    )
            ));
        } catch (Exception ex) {
            log.error("Schema discovery failed for run {}", runId, ex);
            markRunFailed(runId, "SCHEMA_DISCOVERY", ex.getMessage());
        }
    }

    public Map<String, Object> getRunDetail(String runId) {
        KgWorkflowRun run = requireRun(runId);
        Map<String, Object> vo = toRunSummaryVo(run);
        vo.put("schemaDraft", JsonUtils.fromJson(run.getSchemaDraftJson(), KgSchemaDto.class, new KgSchemaDto()));
        vo.put("schemaWarnings", JsonUtils.fromJson(run.getSchemaWarningsJson(), LIST_MAP_TYPE, List.of()));
        vo.put("importSummary", JsonUtils.fromJson(run.getImportSummaryJson(), MAP_TYPE, Map.of()));
        vo.put("checkpoint", JsonUtils.fromJson(run.getCheckpointJson(), MAP_TYPE, Map.of()));
        vo.put("previewStats", computePreviewStats(runId));
        vo.put("traces", eventBus.listTraces(runId));
        return vo;
    }

    // ==================== 断点 1：Schema 审阅、校验与发布 ====================

    public Map<String, Object> updateSchemaDraft(String runId, KgSchemaDto schema) {
        KgWorkflowRun run = requireRun(runId);
        if (schema == null) {
            throw BizException.badRequest("Schema 草稿不能为空");
        }
        int nextVer = (run.getSchemaDraftVersion() == null ? 0 : run.getSchemaDraftVersion()) + 1;
        run.setSchemaDraftJson(JsonUtils.toJson(schema));
        run.setSchemaDraftVersion(nextVer);
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);

        eventBus.recordTrace(runId, "HumanReviewer", "SCHEMA_APPROVAL", "INFO",
                "人工更新了 Schema 草稿至版本 v" + nextVer, Map.of(
                        "entityTypeCount", schema.getEntityTypes().size(),
                        "relationTypeCount", schema.getRelationTypes().size()
                ));

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("schemaDraftVersion", nextVer);
        resp.put("schema", schema);
        return resp;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> validateSchema(String runId) {
        KgWorkflowRun run = requireRun(runId);
        KgSchemaDto schema = JsonUtils.fromJson(run.getSchemaDraftJson(), KgSchemaDto.class, new KgSchemaDto());
        Map<String, Object> validation = qualityValidationService.validateSchema(schema);
        boolean valid = Boolean.TRUE.equals(validation.get("valid"));
        List<Map<String, Object>> warnings = (List<Map<String, Object>>) validation.getOrDefault("warnings", List.of());

        run.setSchemaWarningsJson(JsonUtils.toJson(warnings));
        if (valid) {
            run.setSchemaValidatedVersion(run.getSchemaDraftVersion());
        }
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);

        Map<String, Object> resp = new LinkedHashMap<>(validation);
        resp.put("schemaDraftVersion", run.getSchemaDraftVersion());
        resp.put("schemaValidatedVersion", run.getSchemaValidatedVersion());
        return resp;
    }

    public Map<String, Object> approveSchema(String runId, String applyMode) {
        KgWorkflowRun run = requireRun(runId);
        String mode = "REPLACE".equalsIgnoreCase(applyMode) ? "REPLACE" : "MERGE";
        KgSchemaDto schema = JsonUtils.fromJson(run.getSchemaDraftJson(), KgSchemaDto.class, new KgSchemaDto());

        // 若尚未校验当前版本，自动执行一次校验并拦截阻断性错误
        if (run.getSchemaValidatedVersion() == null || !run.getSchemaValidatedVersion().equals(run.getSchemaDraftVersion())) {
            Map<String, Object> v = qualityValidationService.validateSchema(schema);
            if (!Boolean.TRUE.equals(v.get("valid"))) {
                throw BizException.conflict("Schema 草稿存在阻断错误，请先修复并通过校验后再发布：" + v.get("errors"));
            }
            run.setSchemaValidatedVersion(run.getSchemaDraftVersion());
        }

        KgProject project = projectService.getProjectOrThrow(run.getProjectId());
        GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
        GraphStore.SchemaApplyResult applyResult = store.applySchema(project.getId(), schema, mode);

        String schemaJson = JsonUtils.toJson(schema);
        String schemaHash = JsonUtils.sha256(schemaJson);
        int nextProjectVer = (project.getSchemaVersion() == null ? 0 : project.getSchemaVersion()) + 1;

        project.setActiveSchemaJson(schemaJson);
        project.setSchemaVersion(nextProjectVer);
        project.setSchemaHash(schemaHash);
        project.setUpdatedAt(OffsetDateTime.now());
        projectMapper.updateById(project);

        run.setSchemaApplyMode(mode);
        run.setProgress(45);
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);

        eventBus.recordTrace(runId, "WorkflowOrchestrator", "SCHEMA_APPROVAL", "INFO",
                "已审批发布 Schema v" + nextProjectVer + " 至 " + store.storeType() + "（模式：" + mode + "）",
                Map.of("constraintsCreated", applyResult.constraintsCreated(), "indexesCreated", applyResult.indexesCreated()));

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("projectId", project.getId());
        resp.put("runId", runId);
        resp.put("schemaVersion", nextProjectVer);
        resp.put("schemaHash", schemaHash);
        resp.put("applyMode", mode);
        resp.put("neo4jConstraintsCreated", applyResult.constraintsCreated());
        resp.put("neo4jIndexesCreated", applyResult.indexesCreated());
        resp.put("clearedProjectGraph", applyResult.clearedProjectGraph());
        return resp;
    }

    // ==================== 阶段 2：触发抽取与质量审计 ====================

    public Map<String, Object> triggerExtract(String runId, boolean forceReextract) {
        KgWorkflowRun run = requireRun(runId);
        KgProject project = projectService.getProjectOrThrow(run.getProjectId());
        KgSchemaDto activeSchema = JsonUtils.fromJson(project.getActiveSchemaJson(), KgSchemaDto.class, new KgSchemaDto());
        if (activeSchema.getEntityTypes().isEmpty()) {
            throw BizException.conflict("请先在断点 1 审批并发布 Schema 后，再触发数据抽取");
        }

        run.setStatus("EXTRACTING_DATA");
        run.setCurrentStage("DATA_EXTRACTION");
        run.setProgress(50);
        run.setErrorMessage("");
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);

        eventBus.publishEvent(runId, "STAGE_CHANGED", Map.of(
                "runId", runId,
                "status", "EXTRACTING_DATA",
                "currentStage", "DATA_EXTRACTION",
                "progress", 50,
                "message", "开始执行 ExtractionAgent 抽取与 QualityCriticAgent 质量审计"
        ));

        workflowExecutor.execute(() -> executeExtractionPipeline(runId, forceReextract));
        return toRunSummaryVo(run);
    }

    private void executeExtractionPipeline(String runId, boolean forceReextract) {
        try {
            KgWorkflowRun run = requireRun(runId);
            KgProject project = projectService.getProjectOrThrow(run.getProjectId());
            List<Long> docIds = JsonUtils.fromJson(run.getDocumentIdsJson(), LIST_LONG_TYPE, List.of());
            List<KgDocument> docs = documentService.getProjectDocuments(project.getId(), docIds);
            KgSchemaDto activeSchema = JsonUtils.fromJson(project.getActiveSchemaJson(), KgSchemaDto.class, new KgSchemaDto());
            ExtractionProfileDto profile = JsonUtils.fromJson(project.getExtractionProfileJson(), ExtractionProfileDto.class, new ExtractionProfileDto());

            AgentTraceCallback trace = (agent, stage, type, title, detail) ->
                    eventBus.recordTrace(runId, agent, stage, type, title, detail);

            ExtractionAgent.ExtractionResult extResult = extractionAgent.extract(
                    project.getId(), runId, docs, activeSchema, project.getSchemaHash(),
                    profile, project.getProfileHash(), forceReextract, trace
            );

            GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
            QualityValidationService.ValidationSummary summary = qualityCriticAgent.audit(
                    project.getId(), activeSchema, extResult.records(), store, trace
            );

            // 清理旧候选记录并批量落盘
            recordMapper.delete(new LambdaQueryWrapper<KgExtractionRecord>().eq(KgExtractionRecord::getRunId, runId));
            int nextPreviewVer = (run.getPreviewVersion() == null ? 0 : run.getPreviewVersion()) + 1;
            for (KgExtractionRecord rec : extResult.records()) {
                rec.setId(null);
                rec.setRunId(runId);
                rec.setProjectId(project.getId());
                rec.setPreviewVersion(nextPreviewVer);
                recordMapper.insert(rec);
            }

            run.setPreviewVersion(nextPreviewVer);
            run.setValidatedPreviewVersion(summary.valid() ? nextPreviewVer : 0);
            run.setStatus("WAITING_DATA_REVIEW");
            run.setCurrentStage("DATA_REVIEW");
            run.setProgress(75);
            run.setCheckpointJson(JsonUtils.toJson(Map.of(
                    "checkpoint", "DATA_REVIEW",
                    "fromSnapshot", extResult.fromSnapshot(),
                    "snapshotReuseCount", extResult.fromSnapshot() ? docs.size() : 0,
                    "blockingCount", summary.blockingCount(),
                    "warningCount", summary.warningCount(),
                    "summaryByState", summary.summaryByState()
            )));
            run.setUpdatedAt(OffsetDateTime.now());
            runMapper.updateById(run);

            eventBus.publishEvent(runId, "STAGE_CHANGED", Map.of(
                    "runId", runId,
                    "status", "WAITING_DATA_REVIEW",
                    "currentStage", "DATA_REVIEW",
                    "progress", 75,
                    "message", "已到达断点 2：抽取与质量核查完成，请人工核对冲突与缺失端点后入图"
            ));
            eventBus.publishEvent(runId, "CHECKPOINT_PAUSED", Map.of(
                    "runId", runId,
                    "checkpoint", "DATA_REVIEW",
                    "status", "WAITING_DATA_REVIEW",
                    "summary", summary.summaryByState()
            ));
        } catch (Exception ex) {
            log.error("Extraction pipeline failed for run {}", runId, ex);
            markRunFailed(runId, "DATA_EXTRACTION", ex.getMessage());
        }
    }

    // ==================== 断点 2：数据质量核对、预览图与幂等入图 ====================

    public Map<String, Object> getPreview(
            String runId, String kind, String reviewState, String conflictType, String keyword, int page, int size
    ) {
        KgWorkflowRun run = requireRun(runId);
        List<KgExtractionRecord> all = listRunRecords(runId);
        Map<String, Integer> stats = countStates(all);

        List<KgExtractionRecord> filtered = all.stream()
                .filter(r -> kind == null || kind.isBlank() || kind.equalsIgnoreCase(r.getKind()))
                .filter(r -> reviewState == null || reviewState.isBlank() || reviewState.equalsIgnoreCase(r.getReviewState()))
                .filter(r -> conflictType == null || conflictType.isBlank() || conflictType.equalsIgnoreCase(r.getConflictType()))
                .filter(r -> {
                    if (keyword == null || keyword.isBlank()) return true;
                    String kw = keyword.toLowerCase(Locale.ROOT);
                    return (r.getPrimaryKey() != null && r.getPrimaryKey().toLowerCase(Locale.ROOT).contains(kw))
                            || (r.getLabel() != null && r.getLabel().toLowerCase(Locale.ROOT).contains(kw))
                            || (r.getPropertiesJson() != null && r.getPropertiesJson().toLowerCase(Locale.ROOT).contains(kw));
                })
                .toList();

        int safePage = Math.max(1, page);
        int safeSize = Math.max(1, Math.min(size, 200));
        int from = Math.min((safePage - 1) * safeSize, filtered.size());
        int to = Math.min(from + safeSize, filtered.size());

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("total", filtered.size());
        resp.put("page", safePage);
        resp.put("size", safeSize);
        resp.put("previewVersion", run.getPreviewVersion());
        resp.put("validatedPreviewVersion", run.getValidatedPreviewVersion());
        resp.put("stats", stats);
        resp.put("items", filtered.subList(from, to).stream().map(this::toRecordVo).toList());
        return resp;
    }

    public Map<String, Object> getPreviewGraph(String runId) {
        KgWorkflowRun run = requireRun(runId);
        List<KgExtractionRecord> all = listRunRecords(runId);
        Map<String, GraphDataDto.GraphNode> nodes = new LinkedHashMap<>();
        List<GraphDataDto.GraphEdge> edges = new ArrayList<>();
        Map<String, Integer> stateCounts = countStates(all);

        for (KgExtractionRecord r : all) {
            if ("ENTITY".equalsIgnoreCase(r.getKind())) {
                String ek = Neo4jBoltGraphStore.buildEntityKey(r.getLabel(), r.getPrimaryKey());
                GraphDataDto.GraphNode n = new GraphDataDto.GraphNode();
                n.setId(ek);
                n.setRecordId(r.getId());
                n.setEntityKey(ek);
                n.setLabel(r.getLabel());
                n.setPrimaryKey(r.getPrimaryKey());
                n.setDisplayName(r.getPrimaryKey());
                n.setReviewState(r.getReviewState());
                n.setConflictType(r.getConflictType());
                n.setProperties(JsonUtils.fromJson(r.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>()));
                nodes.put(ek, n);
            }
        }
        for (KgExtractionRecord r : all) {
            if ("RELATIONSHIP".equalsIgnoreCase(r.getKind())) {
                String srcKey = Neo4jBoltGraphStore.buildEntityKey(r.getSourceLabel(), r.getSourcePrimaryKey());
                String tgtKey = Neo4jBoltGraphStore.buildEntityKey(r.getTargetLabel(), r.getTargetPrimaryKey());
                // 为缺失端点提供虚拟占位节点便于前端画布高亮展示 MISSING_ENDPOINT
                if (!nodes.containsKey(srcKey)) {
                    nodes.put(srcKey, ghostNode(srcKey, r.getSourceLabel(), r.getSourcePrimaryKey()));
                }
                if (!nodes.containsKey(tgtKey)) {
                    nodes.put(tgtKey, ghostNode(tgtKey, r.getTargetLabel(), r.getTargetPrimaryKey()));
                }
                GraphDataDto.GraphEdge e = new GraphDataDto.GraphEdge();
                String edgeKey = Neo4jBoltGraphStore.buildEdgeKey(srcKey, r.getLabel(), tgtKey);
                e.setId(edgeKey);
                e.setRecordId(r.getId());
                e.setEdgeKey(edgeKey);
                e.setType(r.getLabel());
                e.setSource(srcKey);
                e.setTarget(tgtKey);
                e.setSourceLabel(r.getSourceLabel());
                e.setSourcePrimaryKey(r.getSourcePrimaryKey());
                e.setTargetLabel(r.getTargetLabel());
                e.setTargetPrimaryKey(r.getTargetPrimaryKey());
                e.setReviewState(r.getReviewState());
                e.setConflictType(r.getConflictType());
                e.setProperties(JsonUtils.fromJson(r.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>()));
                edges.add(e);
            }
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("previewVersion", run.getPreviewVersion());
        resp.put("nodes", new ArrayList<>(nodes.values()));
        resp.put("edges", edges);
        resp.put("stateCounts", stateCounts);
        return resp;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> createPreviewRecord(String runId, Map<String, Object> req) {
        KgWorkflowRun run = requireRun(runId);
        String kind = str(req.get("kind")).toUpperCase(Locale.ROOT);
        if (!"ENTITY".equals(kind) && !"RELATIONSHIP".equals(kind)) {
            throw BizException.badRequest("kind 必须为 ENTITY 或 RELATIONSHIP");
        }
        String label = str(req.get("label"));
        if (label.isBlank()) {
            throw BizException.badRequest("label 不能为空");
        }
        Map<String, Object> props = req.get("properties") instanceof Map<?, ?> m
                ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();

        KgExtractionRecord rec = new KgExtractionRecord();
        rec.setRunId(runId);
        rec.setProjectId(run.getProjectId());
        rec.setKind(kind);
        rec.setGenerationMode("MANUAL");
        rec.setLabel(label);
        if ("ENTITY".equals(kind)) {
            String pk = str(req.get("primaryKey"));
            if (pk.isBlank()) throw BizException.badRequest("实体 primaryKey 不能为空");
            rec.setPrimaryKey(pk);
            props.putIfAbsent("name", pk);
            rec.setSourceLabel("");
            rec.setSourcePrimaryKey("");
            rec.setTargetLabel("");
            rec.setTargetPrimaryKey("");
        } else {
            rec.setSourceLabel(str(req.get("sourceLabel")));
            rec.setSourcePrimaryKey(str(req.get("sourcePrimaryKey")));
            rec.setTargetLabel(str(req.get("targetLabel")));
            rec.setTargetPrimaryKey(str(req.get("targetPrimaryKey")));
            rec.setPrimaryKey(rec.getSourcePrimaryKey() + "->" + rec.getTargetPrimaryKey());
        }
        rec.setPropertiesJson(JsonUtils.toJson(props));
        rec.setRawEvidenceJson("[\"人工新增记录\"]");
        rec.setSourceLocatorsJson("[]");
        rec.setReviewState("READY");
        rec.setConflictType("NONE");
        rec.setImportAction("INSERT");
        rec.setValidationErrorsJson("[]");
        rec.setQualityFingerprint("");
        rec.setQualityReviewed(true);
        rec.setQualityReviewReason("人工手工新增");
        int nextVer = bumpPreviewVersion(run);
        rec.setPreviewVersion(nextVer);
        rec.setCreatedAt(OffsetDateTime.now());
        rec.setUpdatedAt(OffsetDateTime.now());
        recordMapper.insert(rec);

        reevaluateAndPersist(run);
        return toRecordVo(recordMapper.selectById(rec.getId()));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> patchPreviewRecord(String runId, Long recordId, Map<String, Object> req) {
        KgWorkflowRun run = requireRun(runId);
        KgExtractionRecord rec = requireRecord(runId, recordId);

        if (req.containsKey("label") && req.get("label") != null) {
            rec.setLabel(str(req.get("label")));
        }
        if (req.containsKey("primaryKey") && req.get("primaryKey") != null) {
            rec.setPrimaryKey(str(req.get("primaryKey")));
        }
        if (req.containsKey("sourceLabel") && req.get("sourceLabel") != null) {
            rec.setSourceLabel(str(req.get("sourceLabel")));
        }
        if (req.containsKey("sourcePrimaryKey") && req.get("sourcePrimaryKey") != null) {
            rec.setSourcePrimaryKey(str(req.get("sourcePrimaryKey")));
        }
        if (req.containsKey("targetLabel") && req.get("targetLabel") != null) {
            rec.setTargetLabel(str(req.get("targetLabel")));
        }
        if (req.containsKey("targetPrimaryKey") && req.get("targetPrimaryKey") != null) {
            rec.setTargetPrimaryKey(str(req.get("targetPrimaryKey")));
        }
        if (req.get("properties") instanceof Map<?, ?> m) {
            Map<String, Object> merged = new LinkedHashMap<>((Map<String, Object>) m);
            merged.remove("_conflicts");
            rec.setPropertiesJson(JsonUtils.toJson(merged));
            rec.setQualityReviewed(true);
        }
        if (req.containsKey("importAction") && req.get("importAction") != null) {
            String act = str(req.get("importAction")).toUpperCase(Locale.ROOT);
            if ("CREATE".equals(act)) act = "INSERT";
            if ("MERGE".equals(act)) act = "UPDATE";
            if (List.of("INSERT", "UPDATE", "SKIP").contains(act)) {
                rec.setImportAction(act);
            }
        }
        if (req.containsKey("qualityReviewed") && req.get("qualityReviewed") != null) {
            rec.setQualityReviewed(Boolean.TRUE.equals(req.get("qualityReviewed")));
        }
        if (req.containsKey("qualityReviewReason") && req.get("qualityReviewReason") != null) {
            rec.setQualityReviewReason(str(req.get("qualityReviewReason")));
        }
        rec.setPreviewVersion(bumpPreviewVersion(run));
        rec.setUpdatedAt(OffsetDateTime.now());
        recordMapper.updateById(rec);

        reevaluateAndPersist(run);
        return toRecordVo(recordMapper.selectById(recordId));
    }

    public Map<String, Object> deletePreviewRecord(String runId, Long recordId) {
        KgWorkflowRun run = requireRun(runId);
        requireRecord(runId, recordId);
        recordMapper.deleteById(recordId);
        int nextVer = bumpPreviewVersion(run);
        reevaluateAndPersist(run);
        return Map.of("deletedId", recordId, "previewVersion", nextVer);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> reviewPreviewRecord(String runId, Long recordId, Map<String, Object> req) {
        KgWorkflowRun run = requireRun(runId);
        KgExtractionRecord rec = requireRecord(runId, recordId);
        String action = req == null || req.get("action") == null
                ? "FETCH_EVIDENCE" : str(req.get("action")).toUpperCase(Locale.ROOT);

        List<SourceLocatorDto> locators = JsonUtils.fromJson(rec.getSourceLocatorsJson(), LIST_LOC_TYPE, List.of());
        List<Map<String, Object>> evidences = new ArrayList<>();
        for (SourceLocatorDto loc : locators) {
            Map<String, Object> ev = new LinkedHashMap<>();
            ev.put("documentId", loc.getDocumentId());
            ev.put("filename", loc.getFilename());
            ev.put("chunkId", loc.getChunkId());
            ev.put("chunkIndex", loc.getChunkIndex());
            ev.put("pageStart", loc.getPageStart());
            ev.put("pageEnd", loc.getPageEnd());
            ev.put("lineStart", loc.getLineStart());
            ev.put("lineEnd", loc.getLineEnd());
            ev.put("quote", loc.getQuote());
            ev.put("snippet", (loc.getQuote() != null && !loc.getQuote().isBlank()) ? loc.getQuote() : loc.getSnippet());
            if (loc.getChunkId() != null) {
                KgDocumentChunk chunk = chunkMapper.selectById(loc.getChunkId());
                if (chunk != null) {
                    ev.put("chunkIndex", chunk.getChunkIndex());
                    ev.put("content", chunk.getContent());
                } else {
                    ev.put("content", loc.getSnippet());
                }
            } else {
                ev.put("content", loc.getSnippet());
            }
            evidences.add(ev);
        }

        if ("ACCEPT".equals(action)) {
            Map<String, Object> props = JsonUtils.fromJson(rec.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>());
            if (req != null && req.get("resolvedProperties") instanceof Map<?, ?> rp) {
                props.putAll((Map<String, Object>) rp);
            }
            props.remove("_conflicts");
            rec.setPropertiesJson(JsonUtils.toJson(props));
            rec.setQualityReviewed(true);
            rec.setQualityReviewReason(req != null && req.get("reviewReason") != null
                    ? str(req.get("reviewReason")) : "已完成原文核对并人工裁决通过");
            if ("SKIP".equalsIgnoreCase(rec.getImportAction())) {
                rec.setImportAction("UPDATE");
            }
            rec.setPreviewVersion(bumpPreviewVersion(run));
            rec.setUpdatedAt(OffsetDateTime.now());
            recordMapper.updateById(rec);
            reevaluateAndPersist(run);
        } else if ("SKIP".equals(action)) {
            rec.setImportAction("SKIP");
            rec.setReviewState("SKIPPED");
            rec.setQualityReviewed(true);
            rec.setQualityReviewReason(req != null && req.get("reviewReason") != null
                    ? str(req.get("reviewReason")) : "人工原文复核后选择跳过入图");
            rec.setPreviewVersion(bumpPreviewVersion(run));
            rec.setUpdatedAt(OffsetDateTime.now());
            recordMapper.updateById(rec);
            reevaluateAndPersist(run);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("record", toRecordVo(recordMapper.selectById(recordId)));
        resp.put("evidences", evidences);
        return resp;
    }

    public Map<String, Object> batchPreviewAction(String runId, String actionRaw, List<Long> recordIds) {
        KgWorkflowRun run = requireRun(runId);
        String action = actionRaw == null ? "" : actionRaw.trim().toUpperCase(Locale.ROOT);
        List<KgExtractionRecord> all = listRunRecords(runId);
        Set<Long> targetIds = recordIds != null && !recordIds.isEmpty() ? new HashSet<>(recordIds) : null;

        int affected = 0;
        switch (action) {
            case "UPDATE_EXISTING" -> {
                for (KgExtractionRecord r : all) {
                    if (matchesTarget(r, targetIds) && "EXISTS_IN_GRAPH".equalsIgnoreCase(r.getConflictType())) {
                        r.setImportAction("UPDATE");
                        r.setQualityReviewed(true);
                        r.setQualityReviewReason("批量选择覆盖更新库内已有记录");
                        recordMapper.updateById(r);
                        affected++;
                    }
                }
            }
            case "SKIP_EXISTING" -> {
                for (KgExtractionRecord r : all) {
                    if (matchesTarget(r, targetIds) && "EXISTS_IN_GRAPH".equalsIgnoreCase(r.getConflictType())) {
                        r.setImportAction("SKIP");
                        r.setReviewState("SKIPPED");
                        r.setQualityReviewed(true);
                        r.setQualityReviewReason("批量跳过库内已有记录");
                        recordMapper.updateById(r);
                        affected++;
                    }
                }
            }
            case "DEDUPLICATE" -> {
                Map<String, KgExtractionRecord> kept = new HashMap<>();
                for (KgExtractionRecord r : all) {
                    if (!matchesTarget(r, targetIds)) continue;
                    String key = "ENTITY".equalsIgnoreCase(r.getKind())
                            ? "E|" + Neo4jBoltGraphStore.buildEntityKey(r.getLabel(), r.getPrimaryKey())
                            : "R|" + r.getSourceLabel() + "::" + r.getSourcePrimaryKey() + "|" + r.getLabel()
                            + "|" + r.getTargetLabel() + "::" + r.getTargetPrimaryKey();
                    if (!kept.containsKey(key)) {
                        kept.put(key, r);
                    } else {
                        recordMapper.deleteById(r.getId());
                        affected++;
                    }
                }
            }
            case "COMPLETE_MISSING_ENDPOINTS" -> {
                Set<String> existingEntityKeys = new HashSet<>();
                for (KgExtractionRecord r : all) {
                    if ("ENTITY".equalsIgnoreCase(r.getKind()) && !"SKIP".equalsIgnoreCase(r.getImportAction())) {
                        existingEntityKeys.add(Neo4jBoltGraphStore.buildEntityKey(r.getLabel(), r.getPrimaryKey()));
                    }
                }
                for (KgExtractionRecord r : all) {
                    if (!matchesTarget(r, targetIds)) continue;
                    if ("RELATIONSHIP".equalsIgnoreCase(r.getKind()) && "MISSING_ENDPOINT".equalsIgnoreCase(r.getReviewState())) {
                        String srcKey = Neo4jBoltGraphStore.buildEntityKey(r.getSourceLabel(), r.getSourcePrimaryKey());
                        if (!existingEntityKeys.contains(srcKey) && !r.getSourcePrimaryKey().isBlank()) {
                            insertAutoCompletedEntity(run, r.getSourceLabel(), r.getSourcePrimaryKey());
                            existingEntityKeys.add(srcKey);
                            affected++;
                        }
                        String tgtKey = Neo4jBoltGraphStore.buildEntityKey(r.getTargetLabel(), r.getTargetPrimaryKey());
                        if (!existingEntityKeys.contains(tgtKey) && !r.getTargetPrimaryKey().isBlank()) {
                            insertAutoCompletedEntity(run, r.getTargetLabel(), r.getTargetPrimaryKey());
                            existingEntityKeys.add(tgtKey);
                            affected++;
                        }
                    }
                }
            }
            case "SKIP_INVALID" -> {
                for (KgExtractionRecord r : all) {
                    if (!matchesTarget(r, targetIds)) continue;
                    if ("ERROR".equalsIgnoreCase(r.getReviewState()) || "MISSING_ENDPOINT".equalsIgnoreCase(r.getReviewState())) {
                        r.setImportAction("SKIP");
                        r.setReviewState("SKIPPED");
                        r.setQualityReviewed(true);
                        r.setQualityReviewReason("批量跳过无效/缺失端点记录");
                        recordMapper.updateById(r);
                        affected++;
                    }
                }
            }
            case "DELETE" -> {
                for (KgExtractionRecord r : all) {
                    if (targetIds != null ? targetIds.contains(r.getId()) : "SKIPPED".equalsIgnoreCase(r.getReviewState())) {
                        recordMapper.deleteById(r.getId());
                        affected++;
                    }
                }
            }
            default -> throw BizException.badRequest("不支持的批量操作：" + action
                    + "，支持 UPDATE_EXISTING / SKIP_EXISTING / DEDUPLICATE / COMPLETE_MISSING_ENDPOINTS / SKIP_INVALID / DELETE");
        }

        int nextVer = bumpPreviewVersion(run);
        QualityValidationService.ValidationSummary summary = reevaluateAndPersist(run);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("action", action);
        resp.put("affectedCount", affected);
        resp.put("previewVersion", nextVer);
        resp.put("stats", summary.summaryByState());
        return resp;
    }

    public Map<String, Object> validatePreview(String runId) {
        KgWorkflowRun run = requireRun(runId);
        QualityValidationService.ValidationSummary summary = reevaluateAndPersist(run);
        if (summary.valid()) {
            run.setValidatedPreviewVersion(run.getPreviewVersion());
            run.setUpdatedAt(OffsetDateTime.now());
            runMapper.updateById(run);
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("valid", summary.valid());
        resp.put("previewVersion", run.getPreviewVersion());
        resp.put("validatedPreviewVersion", run.getValidatedPreviewVersion());
        resp.put("blockingCount", summary.blockingCount());
        resp.put("warningCount", summary.warningCount());
        resp.put("summaryByState", summary.summaryByState());
        return resp;
    }

    public Map<String, Object> importToGraph(String runId, String idempotencyKey) {
        KgWorkflowRun run = requireRun(runId);
        String key = (idempotencyKey == null || idempotencyKey.isBlank())
                ? "imp_" + runId + "_v" + run.getPreviewVersion()
                : idempotencyKey.trim();

        // 幂等重入保护：已完成且幂等键一致直接返回历史导入摘要
        if ("COMPLETED".equalsIgnoreCase(run.getStatus())
                && (key.equals(run.getImportIdempotencyKey()) || idempotencyKey == null || idempotencyKey.isBlank())) {
            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("runId", runId);
            resp.put("status", "COMPLETED");
            resp.put("idempotentReplay", true);
            resp.put("importSummary", JsonUtils.fromJson(run.getImportSummaryJson(), MAP_TYPE, Map.of()));
            return resp;
        }

        // 乐观锁校验：确保当前 previewVersion 已通过质量校验
        if (run.getValidatedPreviewVersion() == null || !run.getValidatedPreviewVersion().equals(run.getPreviewVersion())) {
            QualityValidationService.ValidationSummary check = reevaluateAndPersist(run);
            if (!check.valid()) {
                throw BizException.conflict("仍有 " + check.blockingCount() + " 条阻断项（冲突/错误/缺失端点）未解决，请先处理并点击复检后再入图");
            }
            run.setValidatedPreviewVersion(run.getPreviewVersion());
        }

        run.setStatus("IMPORTING");
        run.setCurrentStage("GRAPH_IMPORT");
        run.setProgress(88);
        run.setImportIdempotencyKey(key);
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);

        eventBus.publishEvent(runId, "STAGE_CHANGED", Map.of(
                "runId", runId,
                "status", "IMPORTING",
                "currentStage", "GRAPH_IMPORT",
                "progress", 88,
                "message", "正在将核对通过的实体与关系幂等写入 Neo4j 5"
        ));

        try {
            KgProject project = projectService.getProjectOrThrow(run.getProjectId());
            GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
            List<KgExtractionRecord> records = listRunRecords(runId);
            GraphStore.ImportResult importResult = store.upsertVerticesAndEdges(project.getId(), records);
            Map<String, Object> summaryMap = importResult.toSummaryMap();

            run.setStatus("COMPLETED");
            run.setCurrentStage("COMPLETED");
            run.setProgress(100);
            run.setImportSummaryJson(JsonUtils.toJson(summaryMap));
            run.setUpdatedAt(OffsetDateTime.now());
            runMapper.updateById(run);

            eventBus.recordTrace(runId, "GraphImportWorker", "COMPLETED", "INFO",
                    "知识图谱幂等导入完成", summaryMap);
            eventBus.publishEvent(runId, "COMPLETED", Map.of(
                    "runId", runId,
                    "status", "COMPLETED",
                    "importSummary", summaryMap
            ));

            Map<String, Object> resp = new LinkedHashMap<>();
            resp.put("runId", runId);
            resp.put("status", "COMPLETED");
            resp.put("idempotentReplay", false);
            resp.put("importSummary", summaryMap);
            return resp;
        } catch (Exception ex) {
            markRunFailed(runId, "GRAPH_IMPORT", ex.getMessage());
            throw BizException.conflict("图谱导入失败：" + ex.getMessage());
        }
    }

    private QualityValidationService.ValidationSummary reevaluateAndPersist(KgWorkflowRun run) {
        KgProject project = projectService.getProjectOrThrow(run.getProjectId());
        KgSchemaDto schema = JsonUtils.fromJson(project.getActiveSchemaJson(), KgSchemaDto.class, new KgSchemaDto());
        GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
        List<KgExtractionRecord> all = listRunRecords(run.getRunId());
        GraphStore.ExistingGraphSnapshot existing = store.inspectExistingRecords(project.getId(), all);
        QualityValidationService.ValidationSummary summary = qualityValidationService.evaluateAll(schema, all, existing);
        for (KgExtractionRecord r : all) {
            recordMapper.updateById(r);
        }
        return summary;
    }

    private void insertAutoCompletedEntity(KgWorkflowRun run, String label, String primaryKey) {
        KgExtractionRecord e = new KgExtractionRecord();
        e.setRunId(run.getRunId());
        e.setProjectId(run.getProjectId());
        e.setKind("ENTITY");
        e.setGenerationMode("MANUAL");
        e.setLabel(label == null || label.isBlank() ? "Entity" : label);
        e.setPrimaryKey(primaryKey);
        e.setSourceLabel("");
        e.setSourcePrimaryKey("");
        e.setTargetLabel("");
        e.setTargetPrimaryKey("");
        e.setPropertiesJson(JsonUtils.toJson(Map.of("name", primaryKey, "autoCompleted", true)));
        e.setRawEvidenceJson("[\"批量补全缺失端点自动创建\"]");
        e.setSourceLocatorsJson("[]");
        e.setReviewState("READY");
        e.setConflictType("NONE");
        e.setImportAction("INSERT");
        e.setValidationErrorsJson("[]");
        e.setQualityFingerprint("");
        e.setQualityReviewed(true);
        e.setQualityReviewReason("通过 COMPLETE_MISSING_ENDPOINTS 自动补全端点实体");
        e.setPreviewVersion(run.getPreviewVersion() == null ? 1 : run.getPreviewVersion());
        e.setCreatedAt(OffsetDateTime.now());
        e.setUpdatedAt(OffsetDateTime.now());
        recordMapper.insert(e);
    }

    private int bumpPreviewVersion(KgWorkflowRun run) {
        int next = (run.getPreviewVersion() == null ? 0 : run.getPreviewVersion()) + 1;
        run.setPreviewVersion(next);
        run.setUpdatedAt(OffsetDateTime.now());
        runMapper.updateById(run);
        return next;
    }

    private void markRunFailed(String runId, String stage, String errorMessage) {
        KgWorkflowRun run = runMapper.selectById(runId);
        if (run != null) {
            run.setStatus("FAILED");
            run.setCurrentStage(stage);
            run.setErrorMessage(errorMessage == null ? "未知错误" : errorMessage);
            run.setUpdatedAt(OffsetDateTime.now());
            runMapper.updateById(run);
        }
        eventBus.publishEvent(runId, "ERROR", Map.of(
                "runId", runId,
                "status", "FAILED",
                "currentStage", stage,
                "errorMessage", errorMessage == null ? "未知错误" : errorMessage
        ));
    }

    private KgWorkflowRun requireRun(String runId) {
        KgWorkflowRun run = runMapper.selectById(runId);
        if (run == null) {
            throw BizException.notFound("工作流任务不存在：runId=" + runId);
        }
        return run;
    }

    private KgExtractionRecord requireRecord(String runId, Long recordId) {
        KgExtractionRecord rec = recordMapper.selectById(recordId);
        if (rec == null || !runId.equals(rec.getRunId())) {
            throw BizException.notFound("候选记录不存在：recordId=" + recordId);
        }
        return rec;
    }

    private List<KgExtractionRecord> listRunRecords(String runId) {
        return recordMapper.selectList(
                new LambdaQueryWrapper<KgExtractionRecord>()
                        .eq(KgExtractionRecord::getRunId, runId)
                        .orderByAsc(KgExtractionRecord::getId)
        );
    }

    private Map<String, Integer> computePreviewStats(String runId) {
        return countStates(listRunRecords(runId));
    }

    private Map<String, Integer> countStates(List<KgExtractionRecord> records) {
        Map<String, Integer> stats = QualityValidationService.initStateCounts();
        for (KgExtractionRecord r : records) {
            stats.merge(r.getReviewState() == null ? "READY" : r.getReviewState(), 1, Integer::sum);
        }
        return stats;
    }

    private boolean matchesTarget(KgExtractionRecord r, Set<Long> targetIds) {
        return targetIds == null || targetIds.contains(r.getId());
    }

    private GraphDataDto.GraphNode ghostNode(String ek, String label, String pk) {
        GraphDataDto.GraphNode n = new GraphDataDto.GraphNode();
        n.setId(ek);
        n.setEntityKey(ek);
        n.setLabel(label == null ? "Unknown" : label);
        n.setPrimaryKey(pk == null ? "" : pk);
        n.setDisplayName(pk == null ? "" : pk);
        n.setReviewState("MISSING_ENDPOINT");
        return n;
    }

    private Map<String, Object> toRunSummaryVo(KgWorkflowRun run) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("runId", run.getRunId());
        m.put("projectId", run.getProjectId());
        m.put("status", run.getStatus());
        m.put("currentStage", run.getCurrentStage());
        m.put("progress", run.getProgress());
        m.put("documentIds", JsonUtils.fromJson(run.getDocumentIdsJson(), LIST_LONG_TYPE, List.of()));
        m.put("schemaDraftVersion", run.getSchemaDraftVersion());
        m.put("schemaValidatedVersion", run.getSchemaValidatedVersion());
        m.put("schemaApplyMode", run.getSchemaApplyMode());
        m.put("previewVersion", run.getPreviewVersion());
        m.put("validatedPreviewVersion", run.getValidatedPreviewVersion());
        Map<String, Object> cp = JsonUtils.fromJson(run.getCheckpointJson(), MAP_TYPE, Map.of());
        boolean snapReused = Boolean.TRUE.equals(cp.get("fromSnapshot"));
        m.put("snapshotReused", snapReused);
        if (snapReused) {
            Object cnt = cp.getOrDefault("snapshotReuseCount", 0);
            m.put("snapshotReuseCount", cnt);
            m.put("snapshotMessage", "命中 SHA-256 指纹快照缓存，复用 " + cnt + " 份文档历史抽取结果，0 Token 消耗秒级返回！");
        }
        m.put("errorMessage", run.getErrorMessage());
        m.put("createdAt", run.getCreatedAt());
        m.put("updatedAt", run.getUpdatedAt());
        return m;
    }

    private Map<String, Object> toRecordVo(KgExtractionRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.getId());
        m.put("runId", r.getRunId());
        m.put("projectId", r.getProjectId());
        m.put("documentId", r.getDocumentId());
        m.put("kind", r.getKind());
        m.put("generationMode", r.getGenerationMode());
        m.put("label", r.getLabel());
        m.put("primaryKey", r.getPrimaryKey());
        m.put("sourceLabel", r.getSourceLabel());
        m.put("sourcePrimaryKey", r.getSourcePrimaryKey());
        m.put("targetLabel", r.getTargetLabel());
        m.put("targetPrimaryKey", r.getTargetPrimaryKey());
        m.put("properties", JsonUtils.fromJson(r.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>()));
        m.put("rawEvidence", JsonUtils.fromJson(r.getRawEvidenceJson(), LIST_STR_TYPE, List.of()));
        m.put("sourceLocators", JsonUtils.fromJson(r.getSourceLocatorsJson(), LIST_LOC_TYPE, List.of()));
        m.put("reviewState", r.getReviewState());
        m.put("conflictType", r.getConflictType());
        m.put("importAction", r.getImportAction());
        m.put("validationErrors", JsonUtils.fromJson(r.getValidationErrorsJson(), LIST_STR_TYPE, List.of()));
        m.put("qualityFingerprint", r.getQualityFingerprint());
        m.put("qualityReviewed", Boolean.TRUE.equals(r.getQualityReviewed()));
        m.put("qualityReviewReason", r.getQualityReviewReason());
        m.put("previewVersion", r.getPreviewVersion());
        return m;
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
