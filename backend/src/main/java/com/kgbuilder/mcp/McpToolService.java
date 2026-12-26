package com.kgbuilder.mcp;

import com.kgbuilder.agent.GraphQAAgent;
import com.kgbuilder.common.BizException;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.dto.GraphDataDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgProject;
import com.kgbuilder.store.graph.GraphStore;
import com.kgbuilder.store.graph.GraphStoreRouter;
import com.kgbuilder.store.vector.PgVectorStoreService;
import com.kgbuilder.workflow.ProjectService;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 标准 MCP (Model Context Protocol) 工具清单与执行路由器。
 * 对外暴露 kg_get_schema / kg_search_subgraph / kg_hybrid_qa / kg_vector_search / kg_list_projects。
 */
@Service
public class McpToolService {

    private final ProjectService projectService;
    private final GraphStoreRouter graphStoreRouter;
    private final PgVectorStoreService vectorStoreService;
    private final GraphQAAgent graphQAAgent;

    public McpToolService(
            ProjectService projectService,
            GraphStoreRouter graphStoreRouter,
            PgVectorStoreService vectorStoreService,
            GraphQAAgent graphQAAgent
    ) {
        this.projectService = projectService;
        this.graphStoreRouter = graphStoreRouter;
        this.vectorStoreService = vectorStoreService;
        this.graphQAAgent = graphQAAgent;
    }

    public List<Map<String, Object>> listTools() {
        return List.of(
                toolDef("kg_get_schema", "获取指定知识图谱项目当前已发布的本体 Schema（实体类型、属性与关系定义）",
                        Map.of("type", "object",
                                "required", List.of("projectId"),
                                "properties", Map.of(
                                        "projectId", Map.of("type", "integer", "description", "项目 ID")
                                ))),
                toolDef("kg_search_subgraph", "在 Neo4j 知识图谱中按关键词检索 1~3 跳子图与关系路径",
                        Map.of("type", "object",
                                "required", List.of("projectId", "keyword"),
                                "properties", Map.of(
                                        "projectId", Map.of("type", "integer", "description", "项目 ID"),
                                        "keyword", Map.of("type", "string", "description", "实体名或属性关键词"),
                                        "maxHops", Map.of("type", "integer", "description", "最大跳数（1~3，默认 2）")
                                ))),
                toolDef("kg_hybrid_qa", "执行 Hybrid GraphRAG 问答（pgvector 语义召回 + Neo4j 多跳推理 + Agent 综合回答）",
                        Map.of("type", "object",
                                "required", List.of("projectId", "question"),
                                "properties", Map.of(
                                        "projectId", Map.of("type", "integer", "description", "项目 ID"),
                                        "question", Map.of("type", "string", "description", "自然语言问题"),
                                        "topK", Map.of("type", "integer", "description", "向量召回条数（默认 5）"),
                                        "maxHops", Map.of("type", "integer", "description", "图谱推理跳数（默认 3）")
                                ))),
                toolDef("kg_vector_search", "在 PostgreSQL pgvector HNSW 索引中执行语义相似度检索并返回带页/行锚点的文档切片",
                        Map.of("type", "object",
                                "required", List.of("projectId", "query"),
                                "properties", Map.of(
                                        "projectId", Map.of("type", "integer", "description", "项目 ID"),
                                        "query", Map.of("type", "string", "description", "检索语句"),
                                        "topK", Map.of("type", "integer", "description", "返回条数（默认 5）")
                                ))),
                toolDef("kg_list_projects", "列出当前所有知识图谱项目及其文档/构建任务统计",
                        Map.of("type", "object", "properties", Map.of()))
        );
    }

    public Map<String, Object> callTool(String name, Map<String, Object> args) {
        Map<String, Object> safeArgs = args == null ? Map.of() : args;
        try {
            Object data = switch (name) {
                case "kg_list_projects" -> projectService.listProjects();
                case "kg_get_schema" -> {
                    Long pid = requireLong(safeArgs, "projectId");
                    KgProject project = projectService.getProjectOrThrow(pid);
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("projectId", pid);
                    out.put("schemaVersion", project.getSchemaVersion());
                    out.put("schemaHash", project.getSchemaHash());
                    out.put("schema", JsonUtils.fromJson(project.getActiveSchemaJson(), KgSchemaDto.class, new KgSchemaDto()));
                    yield out;
                }
                case "kg_search_subgraph" -> {
                    Long pid = requireLong(safeArgs, "projectId");
                    String keyword = requireString(safeArgs, "keyword");
                    int maxHops = intOrDefault(safeArgs, "maxHops", 2);
                    KgProject project = projectService.getProjectOrThrow(pid);
                    GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
                    List<GraphDataDto.GraphPath> paths = store.queryMultiHopPaths(pid, List.of(keyword), maxHops, 10);
                    yield Map.of("projectId", pid, "keyword", keyword, "maxHops", maxHops, "paths", paths);
                }
                case "kg_vector_search" -> {
                    Long pid = requireLong(safeArgs, "projectId");
                    String query = requireString(safeArgs, "query");
                    int topK = intOrDefault(safeArgs, "topK", 5);
                    projectService.getProjectOrThrow(pid);
                    List<GraphDataDto.VectorHit> hits = vectorStoreService.search(pid, query, topK);
                    yield Map.of("projectId", pid, "query", query, "hits", hits);
                }
                case "kg_hybrid_qa" -> {
                    Long pid = requireLong(safeArgs, "projectId");
                    String question = requireString(safeArgs, "question");
                    int topK = intOrDefault(safeArgs, "topK", 5);
                    int maxHops = intOrDefault(safeArgs, "maxHops", 3);
                    KgProject project = projectService.getProjectOrThrow(pid);
                    GraphStore store = graphStoreRouter.resolve(project.getGraphStoreType());
                    yield graphQAAgent.answer(pid, question, topK, maxHops, store);
                }
                default -> throw BizException.badRequest("未注册的 MCP 工具：" + name);
            };

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("toolName", name);
            result.put("isError", false);
            result.put("content", List.of(Map.of("type", "text", "text", JsonUtils.toJson(data))));
            result.put("data", data);
            return result;
        } catch (Exception ex) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("toolName", name);
            result.put("isError", true);
            result.put("content", List.of(Map.of("type", "text", "text", "Tool error: " + ex.getMessage())));
            return result;
        }
    }

    private Map<String, Object> toolDef(String name, String description, Map<String, Object> inputSchema) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        m.put("inputSchema", inputSchema);
        return m;
    }

    private Long requireLong(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v == null) throw BizException.badRequest("缺少参数：" + key);
        return Long.parseLong(String.valueOf(v));
    }

    private String requireString(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v == null || String.valueOf(v).isBlank()) throw BizException.badRequest("缺少参数：" + key);
        return String.valueOf(v).trim();
    }

    private int intOrDefault(Map<String, Object> args, String key, int def) {
        Object v = args.get(key);
        if (v == null) return def;
        return Integer.parseInt(String.valueOf(v));
    }
}
