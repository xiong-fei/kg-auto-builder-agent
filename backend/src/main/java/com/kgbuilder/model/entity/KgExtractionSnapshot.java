package com.kgbuilder.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

@TableName("kg_extraction_snapshot")
public class KgExtractionSnapshot {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String documentSha256;
    private String schemaHash;
    private String profileHash;
    private String modelName;
    private String recordsJson;
    private OffsetDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public String getDocumentSha256() { return documentSha256; }
    public void setDocumentSha256(String documentSha256) { this.documentSha256 = documentSha256; }
    public String getSchemaHash() { return schemaHash; }
    public void setSchemaHash(String schemaHash) { this.schemaHash = schemaHash; }
    public String getProfileHash() { return profileHash; }
    public void setProfileHash(String profileHash) { this.profileHash = profileHash; }
    public String getModelName() { return modelName; }
    public void setModelName(String modelName) { this.modelName = modelName; }
    public String getRecordsJson() { return recordsJson; }
    public void setRecordsJson(String recordsJson) { this.recordsJson = recordsJson; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
}
