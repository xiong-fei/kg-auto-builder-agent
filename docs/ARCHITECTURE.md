# kg-auto-builder-agent 架构蓝图与前后端接口契约

> 版本：Stage 0 Architecture Baseline (v1.0)  
> 适用对象：Stage 1 后端工程师、前端工程师、联调与验收工程师  
> 核心技术栈：Spring Boot 3.3.10 (JDK 17) + **AgentScope Java 2.0.5** + PostgreSQL 16 (`pgvector` 1024 维 HNSW) + Neo4j 5.26 Community + React/Vue 前端

---

## 1. 系统总体架构与模块边界

遵循 **高内聚、低耦合** 原则，后端按 8 个职责清晰的垂直模块划分，禁止跨层揉杂：

```mermaid
flowchart TB
    FE["Frontend Web Studio (React/Vite)"] -->|REST + SSE| WEB["web/ (Controller + DTO + SSE Emitter)"]

    subgraph Backend["Spring Boot 3 Backend (:8090)"]
        WEB --> WF["workflow/ (双断点 HITL 状态机 + Checkpoint + Snapshot)"]
        WEB --> DOC["document/ (PDF/DOCX/MD/TXT 解析 + 页/行锚点切块)"]
        WEB --> QUA["quality/ (规则校验 + 多口径冲突检测 + 批量治理)"]
        WEB --> MCP["mcp/ (MCP 工具暴露与调用路由)"]

        WF --> AGENT["agent/ (AgentScope 2.0.5 Multi-Agent + Toolkit + Trace Hook)"]
        WF --> QUA
        WF --> GSTORE["store/graph/ (GraphStore 抽象 + Neo4j5 实现)"]
        DOC --> VSTORE["store/vector/ (Embedding + pgvector HNSW 检索)"]
        AGENT --> VSTORE
        AGENT --> GSTORE
        AGENT --> QUA
        MCP --> GSTORE
        MCP --> VSTORE
    end

    VSTORE --> PG[("PostgreSQL 16 + pgvector\n127.0.0.1:5432")]
    WF --> PG
    GSTORE --> NEO[("Neo4j 5.26 Community\nbolt://127.0.0.1:7687")]
    AGENT -.->|DashScope / OpenAI / Fallback| LLM["LLM & Embedding API"]
```

### 模块职责边界清单

| 包路径 (`com.kgbuilder.*`) | 职责边界 | 允许依赖 | 禁止事项 |
| --- | --- | --- | --- |
| `web/` | REST 控制器、请求参数校验、统一响应包装 `ApiResponse`、SSE 推送通道 | `workflow`, `document`, `quality`, `store`, `mcp` | 禁止写 Cypher/SQL 或直接拼 LLM Prompt |
| `agent/` | `SchemaArchitectAgent`、`ExtractionAgent`、`QualityCriticAgent`、`GraphQAAgent`、AgentScope 模型工厂、`Toolkit` 工具与轨迹钩子 | `config`, `store`, `quality`, `document` | 禁止操作 HTTP Servlet / SSE 对象 |
| `workflow/` | 双断点 HITL 状态机（`kg_workflow_run`）、Checkpoint 持久化、幂等导入锁、SHA-256 快照复用、`kg_agent_trace` 写库与事件广播 | `agent`, `document`, `quality`, `store` | 禁止直接耦合具体前端视图结构 |
| `document/` | MD/TXT/PDF (`pdfbox`)/DOCX (`poi-ooxml`) 文本抽取、SHA-256 计算、带 `page/line` 锚点滑窗切块、样例加载 | `store/vector`, `config` | 禁止包含图谱 Schema 推断逻辑 |
| `quality/` | 候选实体/关系校验（必填键/类型/端点完整性）、批内去重、跨文档多口径冲突检测、库内比对、批量修正动作 | `store/graph` | 禁止直接写 Neo4j 正式业务数据 |
| `store/graph/` | `GraphStore` 接口 + `Neo4jGraphStore` 实现：约束索引发布、幂等 `MERGE` 导入、概览查询、1~2 跳邻居扩展、子图路径检索 | `config` | 禁止耦合 Agent 推理流程 |
| `store/vector/` | `EmbeddingService`（DashScope/OpenAI/本地确定性 Hash 向量兜底）、`pgvector` 1024 维写入与余弦相似度 TopK 检索 | `config`, `agent` | 禁止通过 MyBatis-Plus 直接映射 `vector` 列（统一用 `JdbcTemplate` + `CAST(? AS vector)`） |
| `mcp/` | 将图谱概览、实体扩展、Hybrid GraphRAG 问答、文档检索统一封装为标准 MCP 工具清单与调用端点 | `store`, `agent` | 禁止复制业务逻辑，直接复用 Service |

---

## 2. 双库基建与避坑指南

### 2.1 WSL2 Docker 容器启动与连接信息

本机 Docker 运行在 **WSL2 Ubuntu** 内，容器配置位于 [docker-compose.yml](file:///F:/WorkSpace/Project/kg-auto-builder-agent/infra/docker-compose.yml)，初始化脚本位于 [init.sql](file:///F:/WorkSpace/Project/kg-auto-builder-agent/infra/init.sql)：

```bash
wsl.exe -d Ubuntu -- docker compose -f /mnt/f/WorkSpace/Project/kg-auto-builder-agent/infra/docker-compose.yml up -d
```

- **PostgreSQL 16 + pgvector**：`jdbc:postgresql://127.0.0.1:5432/kg_builder`，用户 `kguser` / 密码 `kgpass123`
- **Neo4j 5.26 Community**：Bolt `bolt://127.0.0.1:7687` / HTTP `http://127.0.0.1:7474`，用户 `neo4j` / 密码 `kgbuilder123`

### 2.2 数据表与持久层避坑约定

1. **7 张核心表**：`kg_project`、`kg_document`、`kg_document_chunk`、`kg_workflow_run`、`kg_agent_trace`、`kg_extraction_record`、`kg_extraction_snapshot`。
2. **JSON 字段统一使用 `TEXT`**：避免 MyBatis-Plus 写入 PostgreSQL `JSONB` 列时触发 `column is of type jsonb but expression is of type character varying` 报错；所有需要筛选的字段（`status`、`kind`、`review_state`、`conflict_type`、`import_action`、`label`、`primary_key` 等）均已建为独立结构化列及索引。
3. **1024 维向量列 `embedding vector(1024)` + HNSW 索引**：
   - 兼容 DashScope `text-embedding-v3`/`v4`（1024 维）及 OpenAI `text-embedding-3-small`（指定 `dimensions=1024`）。
   - 读写 `embedding` 列统一在 `store/vector/` 中使用 Spring `JdbcTemplate` 配合 `CAST(? AS vector)`（字符串格式 `"[0.1,0.2,...]"`）或 `com.pgvector.PGvector`，避免 MyBatis-Plus 自动映射 `vector` 类型异常。
   - 当未配置远程 Embedding API Key（`mock-fallback` 模式）时，使用 **确定性词项/字符 N-gram 哈希投影 1024 维 L2 归一化向量** 写入真实 `pgvector`，确保向量索引与余弦检索链路在离线/无 Key 环境下依然 100% 真库跑通。

---

## 3. AgentScope Java 2.0.5 实测 API 速查（Stage 1 零踩坑）

### 3.1 实测可用 Maven 坐标

已在 [pom.xml](file:///F:/WorkSpace/Project/kg-auto-builder-agent/backend/pom.xml) 验证下载、编译、单元测试 100% 通过：

```xml
<dependency>
    <groupId>io.agentscope</groupId>
    <artifactId>agentscope</artifactId>
    <version>2.0.5</version>
</dependency>
```

> **重要避坑**：Maven Central 上的 `agentscope-spring-boot-starter:2.0.5` 可选依赖指向 `spring-boot-autoconfigure:4.0.1`；在 Spring Boot `3.3.10` 中直接使用 `io.agentscope:agentscope:2.0.5` + 自定义工厂类 [AgentScopeProbeConfig.java](file:///F:/WorkSpace/Project/kg-auto-builder-agent/backend/src/main/java/com/kgbuilder/agent/AgentScopeProbeConfig.java) 零冲突且完全可控。

### 3.2 `javap` 实测核心类与精确签名

| 组件 | 实测完整类名（注意 2.x 包路径变化） | 关键调用签名 |
| --- | --- | --- |
| **ReActAgent** | `io.agentscope.core.ReActAgent` | `ReActAgent.builder().name(...).sysPrompt(...).model(model).toolkit(toolkit).maxIters(8).hook(hook).middleware(mw).generateOptions(opts).build()`<br>调用：`Mono<Msg> call(Msg)` / `Mono<Msg> call(String)` / `Mono<Msg> call(Msg, Class<?> outputSchema)` / `Flux<AgentEvent> streamEvents(Msg)`<br>注意：2.0.5 的 Builder **没有** `.memory(...)`，状态存储通过 `.stateStore(AgentStateStore)` 管理（默认 `InMemoryAgentStateStore`）。 |
| **OpenAI 兼容模型** | `io.agentscope.extensions.model.openai.OpenAIChatModel` | `OpenAIChatModel.builder().apiKey(...).baseUrl(...).modelName(...).stream(false).generateOptions(opts).build()`<br>（支持 DeepSeek / SiliconFlow / OpenAI / vLLM，注意包名是 `extensions.model.openai` 而非 `core.model`） |
| **DashScope 模型** | `io.agentscope.extensions.model.dashscope.DashScopeChatModel` | `DashScopeChatModel.builder().apiKey(...).baseUrl(...).modelName(...).stream(false).defaultOptions(opts).build()`<br>（注意：DashScope 的 Builder 方法名是 `.defaultOptions(...)`，OpenAI 是 `.generateOptions(...)`！） |
| **Embedding 模型** | `io.agentscope.core.embedding.EmbeddingModel`<br>`io.agentscope.core.embedding.dashscope.DashScopeTextEmbedding`<br>`io.agentscope.core.embedding.openai.OpenAITextEmbedding` | `DashScopeTextEmbedding.builder().apiKey(...).baseUrl(...).modelName("text-embedding-v3").dimensions(1024).build()`<br>`OpenAITextEmbedding.builder().apiKey(...).baseUrl(...).modelName("text-embedding-3-small").dimensions(1024).build()`<br>调用：`Mono<double[]> embed(TextBlock.builder().text(content).build())` |
| **工具注册与注解** | `io.agentscope.core.tool.Toolkit`<br>`io.agentscope.core.tool.Tool`<br>`io.agentscope.core.tool.ToolParam` | `Toolkit tk = new Toolkit(); tk.registerTool(bean);`<br>`@Tool(name = "...", description = "...")`<br>`@ToolParam(name = "...", required = true, description = "...")` |
| **消息与结构化输出** | `io.agentscope.core.message.Msg`<br>`io.agentscope.core.message.MsgRole`<br>`io.agentscope.core.message.TextBlock` | `Msg.builder().name("user").role(MsgRole.USER).content(TextBlock.builder().text("...").build()).build()`<br>取文本：`reply.getTextContent()`；取结构化 DTO：`reply.getStructuredData(MyDto.class)` |
| **轨迹监控（新旧双方式）** | 新推荐：`io.agentscope.core.middleware.MiddlewareBase` + `ReActAgent.streamEvents(Msg)` (`ToolCallStartEvent`, `ToolResultEndEvent`, `AgentResultEvent`)<br>兼容：`io.agentscope.core.hook.Hook`（2.0.5 可用但已标 `@Deprecated`） | Stage 1 推送 SSE 轨迹建议优先使用 `agent.streamEvents(msg)` 或 `MiddlewareBase`，同时 [AgentScopeProbeConfig.java](file:///F:/WorkSpace/Project/kg-auto-builder-agent/backend/src/main/java/com/kgbuilder/agent/AgentScopeProbeConfig.java) 已验证 `Hook` 兼容可用。 |

---

## 4. 双断点 HITL 工作流状态机

```mermaid
stateDiagram-v2
    [*] --> DRAFT: POST /api/projects/{id}/runs
    DRAFT --> ANALYZING_SCHEMA: 自动启动 SchemaArchitectAgent
    ANALYZING_SCHEMA --> WAITING_SCHEMA_APPROVAL: 断点 1 挂起 (生成 Schema 草稿)
    WAITING_SCHEMA_APPROVAL --> WAITING_SCHEMA_APPROVAL: 修改草稿 / 校验 Schema
    WAITING_SCHEMA_APPROVAL --> EXTRACTING_DATA: Approve 发布约束后触发 POST /extract
    EXTRACTING_DATA --> WAITING_DATA_REVIEW: 断点 2 挂起 (ExtractionAgent + QualityCriticAgent)
    WAITING_DATA_REVIEW --> WAITING_DATA_REVIEW: 人工编辑 / 原文复核 / 批量治理 / 校验
    WAITING_DATA_REVIEW --> IMPORTING: POST /import (幂等入图)
    IMPORTING --> COMPLETED: Neo4j MERGE 完成
    ANALYZING_SCHEMA --> FAILED: 异常
    EXTRACTING_DATA --> FAILED: 异常
    IMPORTING --> FAILED: 异常
```

### 双断点关键护栏（Guardrails）
1. **断点 1（Schema 审批）**：`schema_draft_version` 每次 `PUT /schema/draft` 自增；调用 `POST /schema/validate` 通过后记录 `schema_validated_version = schema_draft_version`；`POST /schema/approve` 校验草稿已验证且无阻断错误后，按 `applyMode` (`MERGE` | `REPLACE`) 更新项目 `active_schema_json` 并在 Neo4j 中创建节点唯一性约束/索引。
2. **断点 2（数据质量核对）**：`preview_version` 在任何单条增删改或批量治理后自增；`POST /preview/validate` 校验无阻断性 `ERROR` / `MISSING_ENDPOINT` / 未决 `CONFLICT` 后记录 `validated_preview_version = preview_version`；`POST /import` 校验幂等键 `import_idempotency_key` 与 `validated_preview_version == preview_version` 后批量写入 Neo4j。

---

## 5. 统一 REST API 与 SSE 契约

### 5.1 通用响应格式与枚举约定

所有非流式 REST 接口统一返回 `application/json`：

```json
{
  "code": 200,
  "message": "ok",
  "data": {}
}
```

错误响应：`code` 为 `400`（参数/校验失败）、`404`（资源不存在）、`409`（状态机冲突/未通过校验/幂等重入）、`500`（系统内部错误），`message` 为通俗易懂的中文提示（包含当前状态、原因与下一步指引）。

**候选记录 6 色复核状态枚举（`reviewState`）**：
- `READY`（绿）：校验通过，可直接入图
- `DERIVED`（青）：Agent 推理衍生关系/属性，建议复核
- `CONFLICT`（橙）：多口径数值冲突、批内重复或与现存图谱冲突
- `ERROR`（红）：必填属性缺失、类型非法或违反 Schema
- `MISSING_ENDPOINT`（紫）：关系起点或终点实体缺失
- `SKIPPED`（灰）：已标记跳过，不写入 Neo4j

---

### 5.2 系统健康检查、运行态模型配置与真库实证指标

- **`GET /api/health`**
  - 响应 `data`：`{ service, timestamp, postgres: { status, pgvectorEnabled, kgTableCount }, neo4j: { status, uri, database }, agentScope: { framework, configuredMode, activeProvider, embeddingDimensions, registeredProbeTools, verifiedClasses } }`
- **`GET /api/system/llm-config`**
  - 获取运行态模型配置（绝不回传明文 Key）：`{ configuredMode, effectiveMode: "real"|"mock", provider, configuredProvider, hasApiKey, apiKeyMasked, baseUrl, model, embeddingModel, embeddingDimensions }`
- **`PUT /api/system/llm-config`**
  - 运行态热切模型配置（仅存内存，不写磁盘）：请求 `{ mode?: "auto"|"real"|"mock", provider?: "dashscope"|"openai", apiKey?, baseUrl?, model?, embeddingModel? }`，返回更新后的脱敏配置
- **`GET /api/system/metrics?projectId={id}`**
  - 真库实证指标：`{ timestamp, projectId, neo4j: { status, storeType, uri, database, browserUrl: "http://localhost:7474", nodeCount, edgeCount, constraintCount, indexCount }, pgvector: { status, pgvectorEnabled, documentCount, chunkCount, vectorizedChunkCount, embeddingDimensions: 1024, hnswIndexName }, llm }`

---

### 5.3 项目管理与抽取规则（Extraction Profile）

| 方法与路径 | 说明 | 请求体 / 查询参数 | 响应 `data` |
| --- | --- | --- | --- |
| `GET /api/projects` | 项目列表（按创建时间倒序） | 无 | `ProjectSummary[]` |
| `POST /api/projects` | 创建项目 | `{ name, description?, domain?, graphStoreType?: "NEO4J" }` | `ProjectDetail` |
| `DELETE /api/projects/{projectId}` | 删除项目（级联清理 PG 及 Neo4j 中该项目数据） | 无 | `{ deletedProjectId }` |
| `GET /api/projects/{projectId}/extraction-profile` | 获取项目抽取规则配置 | 无 | `ExtractionProfile` |
| `PUT /api/projects/{projectId}/extraction-profile` | 保存抽取规则并重算 `profileHash` | `ExtractionProfile` | `{ profile, profileHash }` |

`ExtractionProfile` 结构示例：
```json
{
  "strictSchemaMode": true,
  "enableDerivedRelations": true,
  "dedupStrategy": "BY_LABEL_AND_PRIMARY_KEY",
  "conflictPolicy": "MARK_CONFLICT",
  "chunkSize": 900,
  "chunkOverlap": 150,
  "maxEntitiesPerChunk": 30,
  "customInstructions": "保留数值单位，如 MW、MWh、kV、MVA"
}
```

---

### 5.4 文档管理与定位切块

| 方法与路径 | 说明 | 请求体 / 查询参数 | 响应 `data` |
| --- | --- | --- | --- |
| `POST /api/projects/{projectId}/documents/upload` | 上传文档（支持 `.md`/`.txt`/`.pdf`/`.docx`，自动解析、切块并写入 `pgvector`） | `multipart/form-data`：`files`（支持多文件） | `DocumentVO[]` |
| `POST /api/projects/{projectId}/documents/load-samples` | 一键加载 `samples/` 目录下内置脱敏能源枢纽演示样例（幂等去重） | 无 | `DocumentVO[]` |
| `GET /api/projects/{projectId}/documents` | 查询项目文档列表 | 无 | `DocumentVO[]` |
| `GET /api/documents/{docId}/chunks` | 查询文档带页/行定位锚点的切片列表（用于原文证据跳转高亮） | `?chunkIndex=&page=`（可选） | `DocumentChunkVO[]` |

`DocumentVO`：`{ id, projectId, filename, fileType, contentSha256, charCount, chunkCount, vectorStatus, createdAt }`  
`DocumentChunkVO`：`{ id, documentId, chunkIndex, pageStart, pageEnd, lineStart, lineEnd, content, hasEmbedding }`

---

### 5.5 Agent 构建工作流与 SSE 实时事件

| 方法与路径 | 说明 | 请求体 | 响应 `data` |
| --- | --- | --- | --- |
| `GET /api/projects/{projectId}/runs` | 查询项目历史构建任务列表 | 无 | `WorkflowRunVO[]` |
| `POST /api/projects/{projectId}/runs` | 创建并启动构建任务（进入 `ANALYZING_SCHEMA` → 自动挂起 `WAITING_SCHEMA_APPROVAL`） | `{ documentIds: number[], userGoal?: string }` | `WorkflowRunVO` |
| `GET /api/runs/{runId}` | 查询任务全态（含状态、阶段、进度、Schema 草稿、warnings、预览统计、导入结果、历史轨迹） | 无 | `WorkflowRunDetailVO` |
| `GET /api/runs/{runId}/events` | **SSE 实时事件流**（`text/event-stream`，支持 `?lastTraceId=` 断线重连回放历史 trace 再持续推送增量事件） | 无 | SSE Stream |

**SSE 事件类型与统一载荷**：
事件名（`event:`）取以下 6 类之一，载荷（`data:`）为 JSON：
- `AGENT_TRACE`：`{ id, runId, agentName, stage, eventType, title, detail, createdAt }`
- `STAGE_CHANGED`：`{ runId, status, currentStage, progress, message }`
- `CHECKPOINT_PAUSED`：`{ runId, checkpoint: "SCHEMA_APPROVAL" | "DATA_REVIEW", status, summary }`
- `PROGRESS`：`{ runId, currentStage, progress, completedItems, totalItems, message }`
- `COMPLETED`：`{ runId, status: "COMPLETED", importSummary }`
- `ERROR`：`{ runId, status: "FAILED", currentStage, errorMessage }`

---

### 5.6 断点 1：Schema 审阅、校验与发布

| 方法与路径 | 说明 | 请求体 | 响应 `data` |
| --- | --- | --- | --- |
| `PUT /api/runs/{runId}/schema/draft` | 保存用户编辑后的 Schema 草稿（`schemaDraftVersion + 1`） | `{ schema: KgSchema }` | `{ schemaDraftVersion, schema }` |
| `POST /api/runs/{runId}/schema/validate` | 校验 Schema 草稿（命名合法性、主键定义、关系端点标签存在性、重复定义） | 无（校验当前草稿） | `{ valid, schemaDraftVersion, errors: Issue[], warnings: Issue[] }` |
| `POST /api/runs/{runId}/schema/approve` | 审批发布 Schema（更新项目 `active_schema_json` 与 `schema_hash`，并在 Neo4j 创建约束与索引） | `{ applyMode: "MERGE" | "REPLACE" }` | `{ projectId, schemaVersion, schemaHash, applyMode, neo4jConstraintsCreated }` |

`KgSchema` 结构定义：
```json
{
  "entityTypes": [
    {
      "label": "StorageStation",
      "displayName": "储能站",
      "primaryKey": "name",
      "description": "电化学或长时储能站点",
      "properties": [
        { "name": "name", "type": "STRING", "required": true, "description": "站点标准名称" },
        { "name": "ratedCapacity", "type": "STRING", "required": false, "description": "额定容量（如 40 MWh）" },
        { "name": "ratedPower", "type": "STRING", "required": false, "description": "额定功率（如 20 MW）" }
      ]
    }
  ],
  "relationTypes": [
    {
      "type": "CONNECTS_TO",
      "displayName": "接入",
      "sourceLabel": "StorageStation",
      "targetLabel": "Substation",
      "description": "储能站电气接入变电站",
      "properties": []
    }
  ]
}
```

---

### 5.7 阶段 2 触发与断点 2：数据质量核对与幂等入图

| 方法与路径 | 说明 | 请求体 / 查询参数 | 响应 `data` |
| --- | --- | --- | --- |
| `POST /api/runs/{runId}/extract` | 触发阶段 2 抽取（优先命中 `kg_extraction_snapshot` 快照，除非 `forceReextract=true`；执行 `ExtractionAgent` + `QualityCriticAgent` → 自动挂起 `WAITING_DATA_REVIEW`） | `{ forceReextract?: boolean }` | `WorkflowRunVO` |
| `GET /api/runs/{runId}/preview` | 分页与分类筛选候选记录 | `?kind=ENTITY\|RELATIONSHIP&reviewState=&conflictType=&keyword=&page=1&size=20` | `{ total, page, size, previewVersion, validatedPreviewVersion, stats, items: ExtractionRecordVO[] }` |
| `GET /api/runs/{runId}/preview/graph` | 获取预览图谱点边数据（含 6 色状态映射，用于前端画布直连渲染） | 无 | `{ previewVersion, nodes: PreviewNode[], edges: PreviewEdge[], stateCounts }` |
| `POST /api/runs/{runId}/preview` | 手工新增一条候选实体或关系（`generationMode=MANUAL`） | `ExtractionRecordCreateReq` | `ExtractionRecordVO` |
| `PATCH /api/runs/{runId}/preview/{recordId}` | 修改候选记录属性、标签、`importAction` 或 `reviewState` | `ExtractionRecordPatchReq` | `ExtractionRecordVO` |
| `DELETE /api/runs/{runId}/preview/{recordId}` | 删除候选记录 | 无 | `{ deletedId, previewVersion }` |
| `POST /api/runs/{runId}/preview/{recordId}/review` | 原文复核：根据 `sourceLocators` 拉回对应原文切片并支持一键采纳或标记已复核 | `{ action?: "FETCH_EVIDENCE" \| "ACCEPT" \| "SKIP", resolvedProperties?: object, reviewReason?: string }` | `{ record: ExtractionRecordVO, evidences: EvidenceChunk[] }` |
| `POST /api/runs/{runId}/preview/batch` | 批量质量治理动作 | `{ action: "UPDATE_EXISTING" \| "SKIP_EXISTING" \| "DEDUPLICATE" \| "COMPLETE_MISSING_ENDPOINTS" \| "SKIP_INVALID" \| "DELETE", recordIds?: number[] }` | `{ action, affectedCount, previewVersion, stats }` |
| `POST /api/runs/{runId}/preview/validate` | 全面复检预览数据（通过后刷新 `validatedPreviewVersion`） | 无 | `{ valid, previewVersion, blockingCount, warningCount, summaryByState }` |
| `POST /api/runs/{runId}/import` | 幂等写入 Neo4j（`status` 转为 `IMPORTING` → `COMPLETED`） | `{ idempotencyKey?: string }` | `{ runId, status: "COMPLETED", importSummary: { entitiesCreated, entitiesUpdated, relationsCreated, relationsUpdated, skippedCount, durationMs } }` |

`ExtractionRecordVO` 核心字段：
```json
{
  "id": 101,
  "runId": "run_xxx",
  "documentId": 1,
  "kind": "ENTITY",
  "generationMode": "EXPLICIT",
  "label": "StorageStation",
  "primaryKey": "星海一号磷酸铁锂储能站",
  "sourceLabel": "",
  "sourcePrimaryKey": "",
  "targetLabel": "",
  "targetPrimaryKey": "",
  "properties": { "name": "星海一号磷酸铁锂储能站", "ratedCapacity": "40 MWh / 42 MWh" },
  "rawEvidence": ["额定容量：40 MWh（竣工铭牌标称值）", "运维运行台账按 42 MWh 核算可用容量"],
  "sourceLocators": [
    { "documentId": 1, "filename": "01-星海微电网综合能源枢纽白皮书.md", "chunkId": 3, "pageStart": 1, "lineStart": 41, "lineEnd": 52, "snippet": "..." },
    { "documentId": 2, "filename": "02-星海储能集群运维与故障处置规程.md", "chunkId": 9, "pageStart": 1, "lineStart": 18, "lineEnd": 26, "snippet": "..." }
  ],
  "reviewState": "CONFLICT",
  "conflictType": "MULTI_VALUE_CONFLICT",
  "importAction": "UPDATE",
  "validationErrors": ["属性 ratedCapacity 在两份文档中存在多口径差异: 40 MWh vs 42 MWh"],
  "qualityReviewed": false,
  "qualityReviewReason": "",
  "previewVersion": 1
}
```

---

### 5.8 成品图谱探索与 Hybrid GraphRAG 问答

| 方法与路径 | 说明 | 请求体 / 查询参数 | 响应 `data` |
| --- | --- | --- | --- |
| `GET /api/projects/{projectId}/graph/overview` | 获取项目当前 Neo4j 图谱点边与标签统计 | `?limit=200` | `{ stats: { nodeCount, edgeCount, labelCounts, relTypeCounts }, nodes: GraphNode[], edges: GraphEdge[] }` |
| `GET /api/projects/{projectId}/graph/expand` | 以指定节点为中心执行 1~2 跳子图扩展 | `?nodeId=<id>&hops=1`（`hops` 范围 `1..2`） | `{ centerNodeId, hops, nodes: GraphNode[], edges: GraphEdge[] }` |
| `POST /api/projects/{projectId}/qa` | `GraphQAAgent` Hybrid GraphRAG 问答（pgvector 语义召回 + Neo4j 多跳路径检索 + Agent 综合推理） | `{ question: string, topK?: number, maxHops?: number }` | `GraphQaResponse` |

`GraphQaResponse` 结构：
```json
{
  "answer": "当 PCS-A1 双向储能变流器发生直流侧过压脱网（FAULT-PCS-01）时，将影响星海一号磷酸铁锂储能站及星海 110kV 中心变电站 35 kV I 段母线；应立即启动一级紧急隔离预案 EP-01，由储能系统检修专班（负责人：周明哲）主导处置。",
  "vectorHits": [
    { "documentId": 2, "filename": "02-星海储能集群运维与故障处置规程.md", "chunkId": 12, "pageStart": 1, "lineStart": 48, "lineEnd": 59, "score": 0.89, "snippet": "..." }
  ],
  "graphPaths": [
    { "pathText": "(FaultScenario:PCS 直流侧过压脱网)-[AFFECTS]->(Equipment:PCS-A1 双向储能变流器)-[DEPLOYED_IN]->(StorageStation:星海一号磷酸铁锂储能站)-[CONNECTS_TO]->(Substation:星海 110kV 中心变电站)", "nodeIds": ["..."], "edgeIds": ["..."], "nodeKeys": ["..."], "edgeKeys": ["..."], "hops": 3 }
  ],
  "highlightedNodeKeys": ["FaultScenario::PCS 直流侧过压脱网", "Equipment::PCS-A1 双向储能变流器"],
  "highlightedEdgeKeys": ["FaultScenario::PCS 直流侧过压脱网|AFFECTS|Equipment::PCS-A1 双向储能变流器"],
  "highlightNodeIds": ["FaultScenario::PCS 直流侧过压脱网", "Equipment::PCS-A1 双向储能变流器"],
  "highlightEdgeIds": ["FaultScenario::PCS 直流侧过压脱网|AFFECTS|Equipment::PCS-A1 双向储能变流器"],
  "agentSteps": [
    { "step": 1, "tool": "vector_search_chunks", "summary": "召回 4 条相关运维规程与白皮书切片" },
    { "step": 2, "tool": "graph_multi_hop_search", "summary": "从 PCS-A1 扩展 2 跳找到储能站、变电站、预案 EP-01 与检修专班负责人周明哲" }
  ]
}
```

---

### 5.9 MCP 工具端点

- **`GET /api/mcp/tools`**：列出可供外部 MCP Client / Agent 调用的标准 MCP 工具清单（含 `inputSchema`）：
  - `kg_get_schema`
  - `kg_search_subgraph`
  - `kg_hybrid_qa`
  - `kg_vector_search`
  - `kg_list_projects`
- **`POST /api/mcp/call`**：请求 `{ "name": "kg_hybrid_qa", "arguments": { "projectId": 1, "question": "..." } }`，返回统一 `ApiResponse<{ toolName, isError, content: [{ type: "text", text }], data }>`。

---

## 6. 演示样例与亮点验收剧本

`samples/` 目录已内置两份完全脱敏的能源微电网演示文档：
1. [01-星海微电网综合能源枢纽白皮书.md](file:///F:/WorkSpace/Project/kg-auto-builder-agent/samples/01-%E6%98%9F%E6%B5%B7%E5%BE%AE%E7%94%B5%E7%BD%91%E7%BB%BC%E5%90%88%E8%83%BD%E6%BA%90%E6%9E%A2%E7%BA%BD%E7%99%BD%E7%9A%AE%E4%B9%A6.md)
2. [02-星海储能集群运维与故障处置规程.md](file:///F:/WorkSpace/Project/kg-auto-builder-agent/samples/02-%E6%98%9F%E6%B5%B7%E5%82%A8%E8%83%BD%E9%9B%86%E7%BE%A4%E8%BF%90%E7%BB%B4%E4%B8%8E%E6%95%85%E9%9A%9C%E5%A4%84%E7%BD%AE%E8%A7%84%E7%A8%8B.md)

**推荐面试现场 3 分钟演示主线**：
1. **一键导入样例** → 展示文档解析、页/行锚点切块与 `pgvector` 1024 维向量化。
2. **断点 1（Schema 审批）** → 展示 `SchemaArchitectAgent` 实时 SSE 推理轨迹，自动归纳 `PowerStation`、`StorageStation`、`Substation`、`Equipment`、`Team`、`FaultScenario`、`EmergencyProcedure` 等本体并发布至 Neo4j 约束。
3. **断点 2（质量核对亮点）** → 展示跨文档同名实体自动对齐，并精准捕获两处多口径数值冲突（`星海一号磷酸铁锂储能站` 40 MWh vs 42 MWh、`PCS-A1 双向储能变流器` 5 MW vs 4.5 MW），点击原文复核跳转精准行号、人工裁决后幂等入图。
4. **跨文档多跳 Hybrid GraphRAG 问答** → 提问「PCS-A1 发生直流侧过压脱网会影响哪些站点、启动什么预案、由谁主导处置？」，联动高亮 Neo4j 多跳推理路径（串联文档 2 故障/预案与文档 1 站点/变电站/团队负责人周明哲）与 `pgvector` 原文证据。
