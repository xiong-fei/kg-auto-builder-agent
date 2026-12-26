-- ============================================================================
-- kg-auto-builder-agent PostgreSQL 16 + pgvector Initialization Script
-- 说明：
--   1. 启用 pgvector 扩展，向量列固定为 vector(1024)，兼容 DashScope
--      text-embedding-v3/v4（默认 1024 维）及 OpenAI text-embedding-3-small
--      （通过 dimensions=1024 对齐）。
--   2. JSON 存储字段统一使用 TEXT 类型，避免 MyBatis-Plus 写入 PostgreSQL
--      JSONB 时缺失 PGobject TypeHandler 导致的隐式转换报错；所有查询过滤
--      维度均已显式抽为顶层结构化字段并建立索引。
-- ============================================================================

CREATE EXTENSION IF NOT EXISTS vector;

-- 1. 项目表：维护活跃 Schema、版本哈希、抽取规则配置与图数据库类型
CREATE TABLE IF NOT EXISTS kg_project (
    id                      BIGSERIAL PRIMARY KEY,
    name                    VARCHAR(128) NOT NULL,
    description             TEXT NOT NULL DEFAULT '',
    domain                  VARCHAR(64) NOT NULL DEFAULT 'GENERAL',
    active_schema_json      TEXT NOT NULL DEFAULT '{}',
    schema_version          INT NOT NULL DEFAULT 0,
    schema_hash             VARCHAR(64) NOT NULL DEFAULT '',
    extraction_profile_json TEXT NOT NULL DEFAULT '{}',
    profile_hash            VARCHAR(64) NOT NULL DEFAULT '',
    graph_store_type        VARCHAR(32) NOT NULL DEFAULT 'NEO4J',
    created_at              TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_kg_project_created_at
    ON kg_project (created_at DESC);

-- 2. 文档元信息表：保存原始文本与 SHA-256 指纹
CREATE TABLE IF NOT EXISTS kg_document (
    id              BIGSERIAL PRIMARY KEY,
    project_id      BIGINT NOT NULL REFERENCES kg_project(id) ON DELETE CASCADE,
    filename        VARCHAR(255) NOT NULL,
    file_type       VARCHAR(32) NOT NULL,
    content_sha256  VARCHAR(64) NOT NULL,
    char_count      INT NOT NULL DEFAULT 0,
    chunk_count     INT NOT NULL DEFAULT 0,
    vector_status   VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    raw_text        TEXT NOT NULL DEFAULT '',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_kg_document_project
    ON kg_document (project_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_kg_document_sha256
    ON kg_document (project_id, content_sha256);

-- 3. 带页/行定位锚点的文档切片与向量表（1024 维 + HNSW 余弦索引）
CREATE TABLE IF NOT EXISTS kg_document_chunk (
    id           BIGSERIAL PRIMARY KEY,
    project_id   BIGINT NOT NULL REFERENCES kg_project(id) ON DELETE CASCADE,
    document_id  BIGINT NOT NULL REFERENCES kg_document(id) ON DELETE CASCADE,
    chunk_index  INT NOT NULL,
    page_start   INT NOT NULL DEFAULT 1,
    page_end     INT NOT NULL DEFAULT 1,
    line_start   INT NOT NULL DEFAULT 1,
    line_end     INT NOT NULL DEFAULT 1,
    content      TEXT NOT NULL,
    embedding    vector(1024),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_kg_doc_chunk_doc_order
    ON kg_document_chunk (document_id, chunk_index);

CREATE INDEX IF NOT EXISTS idx_kg_doc_chunk_project
    ON kg_document_chunk (project_id, document_id);

CREATE INDEX IF NOT EXISTS idx_kg_doc_chunk_embedding_hnsw
    ON kg_document_chunk USING hnsw (embedding vector_cosine_ops);

-- 4. 双断点 HITL Agent 工作流实例表
CREATE TABLE IF NOT EXISTS kg_workflow_run (
    run_id                    VARCHAR(64) PRIMARY KEY,
    project_id                BIGINT NOT NULL REFERENCES kg_project(id) ON DELETE CASCADE,
    status                    VARCHAR(40) NOT NULL DEFAULT 'DRAFT',
    current_stage             VARCHAR(40) NOT NULL DEFAULT 'INIT',
    progress                  INT NOT NULL DEFAULT 0,
    document_ids_json         TEXT NOT NULL DEFAULT '[]',
    schema_draft_json         TEXT NOT NULL DEFAULT '{}',
    schema_draft_version      INT NOT NULL DEFAULT 0,
    schema_validated_version  INT NOT NULL DEFAULT 0,
    schema_warnings_json      TEXT NOT NULL DEFAULT '[]',
    schema_apply_mode         VARCHAR(16) NOT NULL DEFAULT 'MERGE',
    preview_version           INT NOT NULL DEFAULT 0,
    validated_preview_version INT NOT NULL DEFAULT 0,
    import_idempotency_key    VARCHAR(128) NOT NULL DEFAULT '',
    import_summary_json       TEXT NOT NULL DEFAULT '{}',
    checkpoint_json           TEXT NOT NULL DEFAULT '{}',
    error_message             TEXT NOT NULL DEFAULT '',
    created_at                TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at                TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_kg_workflow_run_status CHECK (
        status IN (
            'DRAFT',
            'ANALYZING_SCHEMA',
            'WAITING_SCHEMA_APPROVAL',
            'EXTRACTING_DATA',
            'WAITING_DATA_REVIEW',
            'IMPORTING',
            'COMPLETED',
            'FAILED',
            'CANCELLED'
        )
    )
);

CREATE INDEX IF NOT EXISTS idx_kg_workflow_run_project
    ON kg_workflow_run (project_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_kg_workflow_run_status
    ON kg_workflow_run (status);

-- 5. Agent 实时思维与工具调用轨迹表
CREATE TABLE IF NOT EXISTS kg_agent_trace (
    id          BIGSERIAL PRIMARY KEY,
    run_id      VARCHAR(64) NOT NULL REFERENCES kg_workflow_run(run_id) ON DELETE CASCADE,
    agent_name  VARCHAR(64) NOT NULL,
    stage       VARCHAR(40) NOT NULL,
    event_type  VARCHAR(40) NOT NULL,
    title       VARCHAR(255) NOT NULL,
    detail_json TEXT NOT NULL DEFAULT '{}',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_kg_agent_trace_run
    ON kg_agent_trace (run_id, id);

-- 6. 候选实体与关系记录表（断点 2 数据质量核对缓冲区）
CREATE TABLE IF NOT EXISTS kg_extraction_record (
    id                     BIGSERIAL PRIMARY KEY,
    run_id                 VARCHAR(64) NOT NULL REFERENCES kg_workflow_run(run_id) ON DELETE CASCADE,
    project_id             BIGINT NOT NULL REFERENCES kg_project(id) ON DELETE CASCADE,
    document_id            BIGINT REFERENCES kg_document(id) ON DELETE SET NULL,
    kind                   VARCHAR(24) NOT NULL,
    generation_mode        VARCHAR(24) NOT NULL DEFAULT 'EXPLICIT',
    label                  VARCHAR(128) NOT NULL,
    primary_key            VARCHAR(255) NOT NULL DEFAULT '',
    source_label           VARCHAR(128) NOT NULL DEFAULT '',
    source_primary_key     VARCHAR(255) NOT NULL DEFAULT '',
    target_label           VARCHAR(128) NOT NULL DEFAULT '',
    target_primary_key     VARCHAR(255) NOT NULL DEFAULT '',
    properties_json        TEXT NOT NULL DEFAULT '{}',
    raw_evidence_json      TEXT NOT NULL DEFAULT '[]',
    source_locators_json   TEXT NOT NULL DEFAULT '[]',
    review_state           VARCHAR(32) NOT NULL DEFAULT 'READY',
    conflict_type          VARCHAR(40) NOT NULL DEFAULT 'NONE',
    import_action          VARCHAR(24) NOT NULL DEFAULT 'INSERT',
    validation_errors_json TEXT NOT NULL DEFAULT '[]',
    quality_fingerprint    VARCHAR(128) NOT NULL DEFAULT '',
    quality_reviewed       BOOLEAN NOT NULL DEFAULT FALSE,
    quality_review_reason  TEXT NOT NULL DEFAULT '',
    preview_version        INT NOT NULL DEFAULT 1,
    created_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at             TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_kg_record_kind CHECK (kind IN ('ENTITY', 'RELATIONSHIP')),
    CONSTRAINT chk_kg_record_gen_mode CHECK (generation_mode IN ('EXPLICIT', 'DERIVED', 'MANUAL')),
    CONSTRAINT chk_kg_record_review_state CHECK (
        review_state IN ('READY', 'DERIVED', 'CONFLICT', 'ERROR', 'MISSING_ENDPOINT', 'SKIPPED')
    ),
    CONSTRAINT chk_kg_record_import_action CHECK (import_action IN ('INSERT', 'UPDATE', 'SKIP'))
);

CREATE INDEX IF NOT EXISTS idx_kg_ext_record_run_state
    ON kg_extraction_record (run_id, kind, review_state);

CREATE INDEX IF NOT EXISTS idx_kg_ext_record_run_entity_key
    ON kg_extraction_record (run_id, label, primary_key);

CREATE INDEX IF NOT EXISTS idx_kg_ext_record_project
    ON kg_extraction_record (project_id, run_id);

-- 7. SHA-256 指纹快照复用表（文档 + Schema + 抽取规则 + 模型未变时秒级复用）
CREATE TABLE IF NOT EXISTS kg_extraction_snapshot (
    id              BIGSERIAL PRIMARY KEY,
    project_id      BIGINT NOT NULL REFERENCES kg_project(id) ON DELETE CASCADE,
    document_sha256 VARCHAR(64) NOT NULL,
    schema_hash     VARCHAR(64) NOT NULL,
    profile_hash    VARCHAR(64) NOT NULL,
    model_name      VARCHAR(128) NOT NULL,
    records_json    TEXT NOT NULL DEFAULT '[]',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_kg_ext_snapshot_fingerprint
    ON kg_extraction_snapshot (project_id, document_sha256, schema_hash, profile_hash, model_name);
