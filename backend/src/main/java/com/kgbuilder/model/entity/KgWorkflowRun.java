package com.kgbuilder.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

@TableName("kg_workflow_run")
public class KgWorkflowRun {

    @TableId(value = "run_id", type = IdType.INPUT)
    private String runId;
    private Long projectId;
    private String status;
    private String currentStage;
    private Integer progress;
    private String documentIdsJson;
    private String schemaDraftJson;
    private Integer schemaDraftVersion;
    private Integer schemaValidatedVersion;
    private String schemaWarningsJson;
    private String schemaApplyMode;
    private Integer previewVersion;
    private Integer validatedPreviewVersion;
    private String importIdempotencyKey;
    private String importSummaryJson;
    private String checkpointJson;
    private String errorMessage;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCurrentStage() { return currentStage; }
    public void setCurrentStage(String currentStage) { this.currentStage = currentStage; }
    public Integer getProgress() { return progress; }
    public void setProgress(Integer progress) { this.progress = progress; }
    public String getDocumentIdsJson() { return documentIdsJson; }
    public void setDocumentIdsJson(String documentIdsJson) { this.documentIdsJson = documentIdsJson; }
    public String getSchemaDraftJson() { return schemaDraftJson; }
    public void setSchemaDraftJson(String schemaDraftJson) { this.schemaDraftJson = schemaDraftJson; }
    public Integer getSchemaDraftVersion() { return schemaDraftVersion; }
    public void setSchemaDraftVersion(Integer schemaDraftVersion) { this.schemaDraftVersion = schemaDraftVersion; }
    public Integer getSchemaValidatedVersion() { return schemaValidatedVersion; }
    public void setSchemaValidatedVersion(Integer schemaValidatedVersion) { this.schemaValidatedVersion = schemaValidatedVersion; }
    public String getSchemaWarningsJson() { return schemaWarningsJson; }
    public void setSchemaWarningsJson(String schemaWarningsJson) { this.schemaWarningsJson = schemaWarningsJson; }
    public String getSchemaApplyMode() { return schemaApplyMode; }
    public void setSchemaApplyMode(String schemaApplyMode) { this.schemaApplyMode = schemaApplyMode; }
    public Integer getPreviewVersion() { return previewVersion; }
    public void setPreviewVersion(Integer previewVersion) { this.previewVersion = previewVersion; }
    public Integer getValidatedPreviewVersion() { return validatedPreviewVersion; }
    public void setValidatedPreviewVersion(Integer validatedPreviewVersion) { this.validatedPreviewVersion = validatedPreviewVersion; }
    public String getImportIdempotencyKey() { return importIdempotencyKey; }
    public void setImportIdempotencyKey(String importIdempotencyKey) { this.importIdempotencyKey = importIdempotencyKey; }
    public String getImportSummaryJson() { return importSummaryJson; }
    public void setImportSummaryJson(String importSummaryJson) { this.importSummaryJson = importSummaryJson; }
    public String getCheckpointJson() { return checkpointJson; }
    public void setCheckpointJson(String checkpointJson) { this.checkpointJson = checkpointJson; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
