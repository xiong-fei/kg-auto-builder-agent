package com.kgbuilder.web;

import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.workflow.RunEventBus;
import com.kgbuilder.workflow.WorkflowService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class WorkflowController {

    private final WorkflowService workflowService;
    private final RunEventBus eventBus;

    public WorkflowController(WorkflowService workflowService, RunEventBus eventBus) {
        this.workflowService = workflowService;
        this.eventBus = eventBus;
    }

    @GetMapping("/projects/{projectId}/runs")
    public ApiResponse<List<Map<String, Object>>> listRuns(@PathVariable Long projectId) {
        return ApiResponse.ok(workflowService.listProjectRuns(projectId));
    }

    @PostMapping("/projects/{projectId}/runs")
    public ApiResponse<Map<String, Object>> startRun(
            @PathVariable Long projectId,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        List<Long> docIds = parseLongList(req == null ? null : req.get("documentIds"));
        String userGoal = req == null || req.get("userGoal") == null ? "" : String.valueOf(req.get("userGoal"));
        return ApiResponse.ok(workflowService.startRun(projectId, docIds, userGoal));
    }

    @GetMapping("/runs/{runId}")
    public ApiResponse<Map<String, Object>> getRun(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.getRunDetail(runId));
    }

    @GetMapping(value = "/runs/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter subscribeEvents(
            @PathVariable String runId,
            @RequestParam(required = false) Long lastTraceId
    ) {
        return eventBus.subscribe(runId, lastTraceId);
    }

    @PutMapping("/runs/{runId}/schema/draft")
    public ApiResponse<Map<String, Object>> updateSchemaDraft(
            @PathVariable String runId,
            @RequestBody Map<String, Object> req
    ) {
        Object schemaPayload = req.containsKey("schema") ? req.get("schema") : req;
        KgSchemaDto schema = JsonUtils.mapper().convertValue(schemaPayload, KgSchemaDto.class);
        return ApiResponse.ok(workflowService.updateSchemaDraft(runId, schema));
    }

    @PostMapping("/runs/{runId}/schema/validate")
    public ApiResponse<Map<String, Object>> validateSchema(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.validateSchema(runId));
    }

    @PostMapping("/runs/{runId}/schema/approve")
    public ApiResponse<Map<String, Object>> approveSchema(
            @PathVariable String runId,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        String applyMode = req == null || req.get("applyMode") == null ? "MERGE" : String.valueOf(req.get("applyMode"));
        return ApiResponse.ok(workflowService.approveSchema(runId, applyMode));
    }

    @PostMapping("/runs/{runId}/extract")
    public ApiResponse<Map<String, Object>> triggerExtract(
            @PathVariable String runId,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        boolean force = req != null && Boolean.TRUE.equals(req.get("forceReextract"));
        return ApiResponse.ok(workflowService.triggerExtract(runId, force));
    }

    @GetMapping("/runs/{runId}/preview")
    public ApiResponse<Map<String, Object>> getPreview(
            @PathVariable String runId,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String reviewState,
            @RequestParam(required = false) String conflictType,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return ApiResponse.ok(workflowService.getPreview(runId, kind, reviewState, conflictType, keyword, page, size));
    }

    @GetMapping("/runs/{runId}/preview/graph")
    public ApiResponse<Map<String, Object>> getPreviewGraph(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.getPreviewGraph(runId));
    }

    @PostMapping("/runs/{runId}/preview")
    public ApiResponse<Map<String, Object>> createPreviewRecord(
            @PathVariable String runId,
            @RequestBody Map<String, Object> req
    ) {
        return ApiResponse.ok(workflowService.createPreviewRecord(runId, req));
    }

    @PatchMapping("/runs/{runId}/preview/{recordId}")
    public ApiResponse<Map<String, Object>> patchPreviewRecord(
            @PathVariable String runId,
            @PathVariable Long recordId,
            @RequestBody Map<String, Object> req
    ) {
        return ApiResponse.ok(workflowService.patchPreviewRecord(runId, recordId, req));
    }

    @DeleteMapping("/runs/{runId}/preview/{recordId}")
    public ApiResponse<Map<String, Object>> deletePreviewRecord(
            @PathVariable String runId,
            @PathVariable Long recordId
    ) {
        return ApiResponse.ok(workflowService.deletePreviewRecord(runId, recordId));
    }

    @PostMapping("/runs/{runId}/preview/{recordId}/review")
    public ApiResponse<Map<String, Object>> reviewPreviewRecord(
            @PathVariable String runId,
            @PathVariable Long recordId,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        return ApiResponse.ok(workflowService.reviewPreviewRecord(runId, recordId, req));
    }

    @PostMapping("/runs/{runId}/preview/batch")
    public ApiResponse<Map<String, Object>> batchPreview(
            @PathVariable String runId,
            @RequestBody Map<String, Object> req
    ) {
        String action = req.get("action") == null ? "" : String.valueOf(req.get("action"));
        List<Long> recordIds = parseLongList(req.get("recordIds"));
        return ApiResponse.ok(workflowService.batchPreviewAction(runId, action, recordIds));
    }

    @PostMapping("/runs/{runId}/preview/validate")
    public ApiResponse<Map<String, Object>> validatePreview(@PathVariable String runId) {
        return ApiResponse.ok(workflowService.validatePreview(runId));
    }

    @PostMapping("/runs/{runId}/import")
    public ApiResponse<Map<String, Object>> importToGraph(
            @PathVariable String runId,
            @RequestBody(required = false) Map<String, Object> req
    ) {
        String key = req == null || req.get("idempotencyKey") == null ? "" : String.valueOf(req.get("idempotencyKey"));
        return ApiResponse.ok(workflowService.importToGraph(runId, key));
    }

    private List<Long> parseLongList(Object raw) {
        List<Long> result = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    result.add(Long.parseLong(String.valueOf(item)));
                }
            }
        }
        return result;
    }
}
