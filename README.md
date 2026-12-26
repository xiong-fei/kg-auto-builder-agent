# 🕸️ KG Auto-Builder Agent · 通用知识图谱自动构建与 Hybrid GraphRAG 智能体工作台

> **Spring Boot 3.3 + AgentScope Java 2.0.5 + Neo4j 5 + PostgreSQL 16 (pgvector HNSW) + Vue 3 / AntV G6 v5**  
> 一套面向复杂行业文档的**双断点人机协同（HITL）**多 Agent 知识图谱自动构建、质量审计与「建完即问」混合图谱检索系统。

---

## ✨ 核心定位与面试亮点

1. **AgentScope Java 2.0.5 原生多 Agent 协同**：
   - 基于实测通过的 `io.agentscope:agentscope:2.0.5`（`ReActAgent`、`DashScopeChatModel`、`OpenAIChatModel`、`Toolkit` / `@Tool`、`streamEvents`）构建 4 个职责清晰的专职子 Agent：`SchemaDiscoveryAgent`、`ExtractionAgent`、`QualityCriticAgent`、`GraphQAAgent`。
   - **真模型 + 高保真演示双引擎**：支持通过环境变量 `.env` 或前端顶栏弹窗**运行态内存热切** `auto / real / mock`（绝不落盘或回传明文 Key），无 Key 环境下依然 100% 真库跑通全链路。
2. **双断点 HITL 持久化状态机 + SSE 断线重连回放**：
   - **断点 1（Schema 审批）**：自动归纳实体与关系本体，主动标注「模型常识补全、无原文依据」节点并生成警告，人工在 G6 画布可视化编辑、校验后按 `MERGE | REPLACE` 发布真实 Neo4j 约束与索引。
   - **断点 2（质量核对与幂等入图）**：6 态复核体系（`READY` / `DERIVED` / `CONFLICT` / `ERROR` / `MISSING_ENDPOINT` / `SKIPPED`），自动检出跨文档多口径数值冲突并支持**双文档原文荧光高亮复核、人工裁决、6 种一键批量治理与幂等 `UNWIND MERGE` 入图**。
   - **SHA-256 指纹快照复用**：文档 + Schema + 抽取规则 + 模型指纹未变时秒级复用 `kg_extraction_snapshot`，0 Token 消耗。
3. **双真库工程实证（GraphStore SPI + PGVector 1024d HNSW）**：
   - **图存储 SPI**：默认 `Neo4jBoltGraphStore` 直连 Neo4j 5.26（按 `projectId + entityKey` 严格多项目隔离），并内置 `TuGraphBoltGraphStore` 策略适配器展示平滑切换能力。
   - **向量存储**：PostgreSQL 16 + `pgvector` 1024 维 HNSW 余弦索引（`idx_kg_doc_chunk_embedding_hnsw`），每段切片精确保留 `pageStart/pageEnd` 与 `lineStart/lineEnd` 锚点。
4. **Hybrid GraphRAG 建完即问 + G6 画布联动高亮**：
   - `GraphQAAgent` 并行执行 **PGVector 余弦 + RRF 召回** 与 **Neo4j 1~3 跳多跳子图推理**，回答附带原文页/行依据与多跳路径卡片，点击「📍画布定位」即时高亮对应节点与推理边。
5. **标准 MCP (Model Context Protocol) 工具暴露**：
   - 通过 `GET /api/mcp/tools` 与 `POST /api/mcp/call` 暴露 `kg_get_schema`、`kg_search_subgraph`、`kg_hybrid_qa`、`kg_vector_search`、`kg_list_projects` 5 个标准 MCP 工具，内置前端 MCP 调试抽屉现场实测。

---

## 🏗️ 系统总体架构

```mermaid
flowchart TB
    FE["Vue 3 + Element Plus + AntV G6 v5 工作台 (:5173)"] -->|REST + SSE (/api)| WEB["web/ REST & SSE 控制器"]

    subgraph Backend["Spring Boot 3.3.10 + AgentScope Java 2.0.5 (:8090)"]
        WEB --> WF["workflow/ 双断点 HITL 状态机 + RunEventBus"]
        WEB --> DOC["document/ PDF/DOCX/MD 解析 + 页/行锚点切块"]
        WEB --> MCP["mcp/ 标准 MCP 工具清单与调用路由"]

        WF --> AGENT["agent/ 4大专职子 Agent + RuntimeLlmConfigService"]
        WF --> QUA["quality/ 6态质量规则校验 + 冲突审计 + 批量治理"]
        WF --> GSTORE["store/graph/ GraphStore SPI (Neo4j 5 / TuGraph)"]
        DOC --> VSTORE["store/vector/ 1024d Embedding + pgvector HNSW"]
        AGENT --> VSTORE
        AGENT --> GSTORE
        AGENT --> QUA
        MCP --> GSTORE
        MCP --> VSTORE
    end

    VSTORE --> PG[("PostgreSQL 16 + pgvector\n127.0.0.1:5432")]
    WF --> PG
    GSTORE --> NEO[("Neo4j 5.26 Community\nbolt://127.0.0.1:7687")]
    AGENT -.->|DashScope / OpenAI / Demo Fallback| LLM["LLM & Embedding API"]
```

---

## 🚦 双断点 HITL 9 态状态机

```mermaid
stateDiagram-v2
    [*] --> DRAFT: POST /api/projects/{id}/runs
    DRAFT --> ANALYZING_SCHEMA: 自动启动 SchemaDiscoveryAgent
    ANALYZING_SCHEMA --> WAITING_SCHEMA_APPROVAL: ⏸️ 断点 1 挂起（审阅 Schema 与常识告警）
    WAITING_SCHEMA_APPROVAL --> WAITING_SCHEMA_APPROVAL: 编辑草稿 / 校验 / 人工确认
    WAITING_SCHEMA_APPROVAL --> EXTRACTING_DATA: Approve 发布 Neo4j 约束后触发 POST /extract
    EXTRACTING_DATA --> WAITING_DATA_REVIEW: ⏸️ 断点 2 挂起（ExtractionAgent + QualityCriticAgent）
    WAITING_DATA_REVIEW --> WAITING_DATA_REVIEW: 原文复核 / 冲突裁决 / 6种批量治理 / 复检
    WAITING_DATA_REVIEW --> IMPORTING: POST /import（乐观锁 + 幂等键）
    IMPORTING --> COMPLETED: Neo4j UNWIND MERGE 完成
    ANALYZING_SCHEMA --> FAILED: 异常
    EXTRACTING_DATA --> FAILED: 异常
    IMPORTING --> FAILED: 异常
```

---

## 🚀 本机一键启动与停止指南

### 前置依赖
- **JDK 17+** & **Maven 3.9+**
- **Node.js 20+** & **pnpm**
- **Docker Compose**（Windows 本机通过 WSL2 Ubuntu 内 Docker 运行）

### 1. 启动 PostgreSQL 16 (`pgvector`) 与 Neo4j 5.26 真库容器
```powershell
# Windows + WSL2 Ubuntu
wsl.exe -d Ubuntu -- docker compose -f /mnt/f/WorkSpace/Project/kg-auto-builder-agent/infra/docker-compose.yml up -d --wait
```
- PostgreSQL：`127.0.0.1:5432`（DB=`kg_builder`，用户=`kguser`，密码=`kgpass123`）
- Neo4j Browser：[http://localhost:7474](http://localhost:7474) / Bolt：`bolt://127.0.0.1:7687`（用户=`neo4j`，密码=`kgbuilder123`）

### 2. 配置模型环境变量（可选，默认无 Key 即可高保真演示）
```powershell
Copy-Item backend\.env.example backend\.env
# 如需调用真实大模型，编辑 backend\.env 填入 DASHSCOPE_API_KEY 或 OPENAI_API_KEY
# 也可直接启动后，点击前端顶栏「🧠 模型配置」弹窗在内存态热切换 real / mock！
```

### 3. 启动后端（端口 `8090`）
```powershell
mvn -f backend/pom.xml spring-boot:run
```
健康检查：`curl http://127.0.0.1:8090/api/health`

### 4. 启动前端工作台（端口 `5173`）
```powershell
cd frontend
pnpm install
pnpm dev
```
浏览器打开：[http://127.0.0.1:5173](http://127.0.0.1:5173)（已配置 Vite `/api` 代理转发至 `127.0.0.1:8090`，支持 SSE 无缓冲直通）

### 5. 一键停止与释放端口
- 前后端开发终端分别按 `Ctrl + C` 即可释放 `5173` 与 `8090` 端口。
- 停止数据库容器（保留数据卷）：
  ```powershell
  wsl.exe -d Ubuntu -- docker compose -f /mnt/f/WorkSpace/Project/kg-auto-builder-agent/infra/docker-compose.yml down
  ```

---

## 🎬 3~5 分钟面试现场演示剧本（星海微电网双文档）

仓库 `samples/` 已内置两份完全脱敏的综合能源枢纽文档：
- `samples/01-星海微电网综合能源枢纽白皮书.md`
- `samples/02-星海储能集群运维与故障处置规程.md`

推荐演示动线：
1. **Step 1 · 文档接入与向量化（30s）**：新建项目 → 点击「⚡ 一键加载星海演示文档」→ 展示 2 份文档自动切分为 12 个带 `P/L` 锚点的切片并写入 PGVector 1024 维 HNSW 索引 → 打开顶栏「🗄️ 双库实证」查看真实计数。
2. **Step 2 · 断点 1 Schema 审阅（60s）**：点击「启动自动建模」→ 右侧实时 SSE 轨迹流展示 `SchemaDiscoveryAgent` 4 阶段推理 → 点击「校验问题定位」跳至橙色虚线节点 `CarbonQuotaAccount`（模型常识补全、无原文依据）→ 人工决定保留或删除 → 选择 `MERGE` 发布真实约束至 Neo4j。
3. **Step 3 · 断点 2 质量核对与入图（90s）**：点击「开始批量抽取」→ 展示 6 态分布（精准捕获 **2 处跨文档多口径冲突**：`星海一号磷酸铁锂储能站` 40 MWh vs 42 MWh、`PCS-A1` 5 MW vs 4.5 MW，以及 **1 条 `DERIVED` 派生关系** 与 **1 条 `MISSING_ENDPOINT` 缺失端点**）→ 点开冲突记录展示双文档荧光高亮原文并一键裁决 → 点「一键补全缺失端点」→ 校验 0 阻断后幂等导入 Neo4j（可再次点击演示幂等保护 & 重新抽取演示 SHA-256 快照 0 Token 复用）。
4. **Step 4 · 探索与 Hybrid GraphRAG 问答（60s）**：在 G6 成品画布查看 22 节点 34 边，双击节点展开邻接子图 → 点击预设提问气泡「*PCS-A1 发生直流侧过压脱网会影响哪些站点、启动什么预案、由谁主导处置？*」→ 展示跨文档多跳答案（串联文档 2 故障/预案 `EP-01` 与文档 1 站点/变电站/负责人 `周明哲`），点击路径「📍画布定位」联动紫色光晕高亮子图。
5. **加分项 · 顶栏 MCP 调试台 & Neo4j Browser（30s）**：打开「🔌 MCP 工具」实测调用 `kg_hybrid_qa` / `kg_get_schema`，并打开 `http://localhost:7474` 实证真库落盘节点与关系。

---

## 📁 仓库结构

```text
kg-auto-builder-agent/
├── infra/                     # WSL2 Docker Compose (PG16+pgvector, Neo4j 5.26) 与 7 表初始化 SQL
├── backend/                   # Spring Boot 3.3.10 + AgentScope Java 2.0.5 完整后端
│   └── src/main/java/com/kgbuilder/
│       ├── agent/             # 4大专职子 Agent + RuntimeLlmConfigService
│       ├── document/          # PDF/DOCX/MD/TXT 解析与页/行锚点切块
│       ├── store/vector/      # 1024d EmbeddingClient + PgVectorStoreService
│       ├── store/graph/       # GraphStore SPI + Neo4jBoltGraphStore + TuGraphBoltGraphStore
│       ├── quality/           # 6态质量规则审计引擎
│       ├── workflow/          # 双断点 HITL 状态机 + SSE RunEventBus
│       ├── mcp/               # 标准 MCP 工具端点服务
│       └── web/               # REST & SSE 控制器
├── frontend/                  # Vue 3 + TypeScript + Element Plus + AntV G6 v5 四步向导工作台
├── samples/                   # 星海微电网综合能源枢纽脱敏演示双文档
└── docs/ARCHITECTURE.md       # 完整架构蓝图、AgentScope 2.0.5 API 速查与前后端接口契约
```

详细接口契约与 AgentScope 2.0.5 实测 API 速查请参阅 [docs/ARCHITECTURE.md](./docs/ARCHITECTURE.md)。
