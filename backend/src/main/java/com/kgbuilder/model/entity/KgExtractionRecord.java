package com.kgbuilder.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

@TableName("kg_extraction_record")
public class KgExtractionRecord {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String runId;
    private Long projectId;
    private Long documentId;
    private String kind;
    private String generationMode;
    private String label;
    private String primaryKey;
    private String sourceLabel;
    private String sourcePrimaryKey;
    private String targetLabel;
    private String targetPrimaryKey;
    private String propertiesJson;
    private String rawEvidenceJson;
    private String sourceLocatorsJson;
    private String reviewState;
    private String conflictType;
    private String importAction;
    private String validationErrorsJson;
    private String qualityFingerprint;
    private Boolean qualityReviewed;
    private String qualityReviewReason;
    private Integer previewVersion;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRunId() { return runId; }
    public void setRunId(String runId) { this.runId = runId; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public Long getDocumentId() { return documentId; }
    public void setDocumentId(Long documentId) { this.documentId = documentId; }
    public String getKind() { return kind; }
    public void setKind(String kind) { this.kind = kind; }
    public String getGenerationMode() { return generationMode; }
    public void setGenerationMode(String generationMode) { this.generationMode = generationMode; }
    public String getLabel() { return label; }
    public void setLabel(String label) { this.label = label; }
    public String getPrimaryKey() { return primaryKey; }
    public void setPrimaryKey(String primaryKey) { this.primaryKey = primaryKey; }
    public String getSourceLabel() { return sourceLabel; }
    public void setSourceLabel(String sourceLabel) { this.sourceLabel = sourceLabel; }
    public String getSourcePrimaryKey() { return sourcePrimaryKey; }
    public void setSourcePrimaryKey(String sourcePrimaryKey) { this.sourcePrimaryKey = sourcePrimaryKey; }
    public String getTargetLabel() { return targetLabel; }
    public void setTargetLabel(String targetLabel) { this.targetLabel = targetLabel; }
    public String getTargetPrimaryKey() { return targetPrimaryKey; }
    public void setTargetPrimaryKey(String targetPrimaryKey) { this.targetPrimaryKey = targetPrimaryKey; }
    public String getPropertiesJson() { return propertiesJson; }
    public void setPropertiesJson(String propertiesJson) { this.propertiesJson = propertiesJson; }
    public String getRawEvidenceJson() { return rawEvidenceJson; }
    public void setRawEvidenceJson(String rawEvidenceJson) { this.rawEvidenceJson = rawEvidenceJson; }
    public String getSourceLocatorsJson() { return sourceLocatorsJson; }
    public void setSourceLocatorsJson(String sourceLocatorsJson) { this.sourceLocatorsJson = sourceLocatorsJson; }
    public String getReviewState() { return reviewState; }
    public void setReviewState(String reviewState) { this.reviewState = reviewState; }
    public String getConflictType() { return conflictType; }
    public void setConflictType(String conflictType) { this.conflictType = conflictType; }
    public String getImportAction() { return importAction; }
    public void setImportAction(String importAction) { this.importAction = importAction; }
    public String getValidationErrorsJson() { return validationErrorsJson; }
    public void setValidationErrorsJson(String validationErrorsJson) { this.validationErrorsJson = validationErrorsJson; }
    public String getQualityFingerprint() { return qualityFingerprint; }
    public void setQualityFingerprint(String qualityFingerprint) { this.qualityFingerprint = qualityFingerprint; }
    public Boolean getQualityReviewed() { return qualityReviewed; }
    public void setQualityReviewed(Boolean qualityReviewed) { this.qualityReviewed = qualityReviewed; }
    public String getQualityReviewReason() { return qualityReviewReason; }
    public void setQualityReviewReason(String qualityReviewReason) { this.qualityReviewReason = qualityReviewReason; }
    public Integer getPreviewVersion() { return previewVersion; }
    public void setPreviewVersion(Integer previewVersion) { this.previewVersion = previewVersion; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
