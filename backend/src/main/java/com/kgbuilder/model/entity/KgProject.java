package com.kgbuilder.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.OffsetDateTime;

@TableName("kg_project")
public class KgProject {

    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String description;
    private String domain;
    private String activeSchemaJson;
    private Integer schemaVersion;
    private String schemaHash;
    private String extractionProfileJson;
    private String profileHash;
    private String graphStoreType;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getDomain() { return domain; }
    public void setDomain(String domain) { this.domain = domain; }
    public String getActiveSchemaJson() { return activeSchemaJson; }
    public void setActiveSchemaJson(String activeSchemaJson) { this.activeSchemaJson = activeSchemaJson; }
    public Integer getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(Integer schemaVersion) { this.schemaVersion = schemaVersion; }
    public String getSchemaHash() { return schemaHash; }
    public void setSchemaHash(String schemaHash) { this.schemaHash = schemaHash; }
    public String getExtractionProfileJson() { return extractionProfileJson; }
    public void setExtractionProfileJson(String extractionProfileJson) { this.extractionProfileJson = extractionProfileJson; }
    public String getProfileHash() { return profileHash; }
    public void setProfileHash(String profileHash) { this.profileHash = profileHash; }
    public String getGraphStoreType() { return graphStoreType; }
    public void setGraphStoreType(String graphStoreType) { this.graphStoreType = graphStoreType; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
}
