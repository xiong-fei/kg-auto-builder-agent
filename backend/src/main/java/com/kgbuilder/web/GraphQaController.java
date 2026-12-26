package com.kgbuilder.web;

import com.kgbuilder.agent.GraphQAAgent;
import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.common.BizException;
import com.kgbuilder.model.entity.KgProject;
import com.kgbuilder.store.graph.GraphStore;
import com.kgbuilder.store.graph.GraphStoreRouter;
import com.kgbuilder.workflow.ProjectService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/projects/{projectId}")
public class GraphQaController {

    private final ProjectService projectService;
    private final GraphStoreRouter graphStoreRouter;
    private final GraphQAAgent graphQAAgent;

    public GraphQaController(
            ProjectService projectService,
            GraphStoreRouter graphStoreRouter,
            GraphQAAgent graphQAAgent
    ) {
        this.projectService = projectService;
        this.graphStoreRouter = graphStoreRouter;
        this.graphQAAgent = graphQAAgent;
    }

    @GetMapping("/graph/overview")
    public ApiResponse<Map<String, Object>> graphOverview(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = "200") int limit
    ) {
        KgProject project = projectService.getProjectOrThrow(projectId);
        GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
        GraphStore.GraphOverviewResult ov = store.getGraphOverview(projectId, limit);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("nodeCount", ov.nodeCount());
        stats.put("edgeCount", ov.edgeCount());
        stats.put("labelCounts", ov.labelCounts());
        stats.put("relTypeCounts", ov.relTypeCounts());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("stats", stats);
        data.put("nodes", ov.nodes());
        data.put("edges", ov.edges());
        return ApiResponse.ok(data);
    }

    @GetMapping("/graph/expand")
    public ApiResponse<Map<String, Object>> graphExpand(
            @PathVariable Long projectId,
            @RequestParam String nodeId,
            @RequestParam(defaultValue = "1") int hops
    ) {
        KgProject project = projectService.getProjectOrThrow(projectId);
        GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
        GraphStore.GraphExpandResult ex = store.expandSubgraph(projectId, nodeId, hops);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("centerNodeId", ex.centerNodeId());
        data.put("hops", ex.hops());
        data.put("nodes", ex.nodes());
        data.put("edges", ex.edges());
        return ApiResponse.ok(data);
    }

    @PostMapping("/qa")
    public ApiResponse<Map<String, Object>> hybridQa(
            @PathVariable Long projectId,
            @RequestBody Map<String, Object> req
    ) {
        String question = req.get("question") == null ? "" : String.valueOf(req.get("question")).trim();
        if (question.isBlank()) {
            throw BizException.badRequest("请输入您想询问的图谱问题");
        }
        int topK = req.get("topK") == null ? 5 : Integer.parseInt(String.valueOf(req.get("topK")));
        int maxHops = req.get("maxHops") == null ? 3 : Integer.parseInt(String.valueOf(req.get("maxHops")));

        KgProject project = projectService.getProjectOrThrow(projectId);
        GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
        return ApiResponse.ok(graphQAAgent.answer(projectId, question, topK, maxHops, store));
    }
}
