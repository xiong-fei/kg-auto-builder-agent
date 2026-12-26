package com.kgbuilder.web;

import com.kgbuilder.agent.RuntimeLlmConfigService;
import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.store.graph.GraphStore;
import com.kgbuilder.store.graph.GraphStoreRouter;
import com.kgbuilder.store.vector.PgVectorStoreService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/system")
public class SystemController {

    private final RuntimeLlmConfigService llmConfigService;
    private final GraphStoreRouter graphStoreRouter;
    private final PgVectorStoreService vectorStoreService;

    public SystemController(
            RuntimeLlmConfigService llmConfigService,
            GraphStoreRouter graphStoreRouter,
            PgVectorStoreService vectorStoreService
    ) {
        this.llmConfigService = llmConfigService;
        this.graphStoreRouter = graphStoreRouter;
        this.vectorStoreService = vectorStoreService;
    }

    @GetMapping("/llm-config")
    public ApiResponse<Map<String, Object>> getLlmConfig() {
        return ApiResponse.ok(llmConfigService.getPublicConfig());
    }

    @PutMapping("/llm-config")
    public ApiResponse<Map<String, Object>> updateLlmConfig(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok("运行态模型配置已更新（仅存内存）", llmConfigService.updateConfig(req));
    }

    @GetMapping("/metrics")
    public ApiResponse<Map<String, Object>> getSystemMetrics(
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false, defaultValue = "NEO4J") String storeType
    ) {
        GraphStore store = graphStoreRouter.resolve(storeType);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("timestamp", OffsetDateTime.now().toString());
        result.put("projectId", projectId);
        result.put("neo4j", store.getStoreMetrics(projectId));
        result.put("pgvector", vectorStoreService.getVectorMetrics(projectId));
        result.put("llm", llmConfigService.getPublicConfig());
        return ApiResponse.ok(result);
    }
}
