package com.kgbuilder.model.dto;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class GraphDataDto {

    private GraphDataDto() {}

    public static class GraphNode {
        private String id;
        private Long recordId;
        private String entityKey;
        private String label;
        private String primaryKey;
        private String displayName;
        private String reviewState;
        private String conflictType;
        private Map<String, Object> properties = new LinkedHashMap<>();

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public Long getRecordId() { return recordId; }
        public void setRecordId(Long recordId) { this.recordId = recordId; }
        public String getEntityKey() { return entityKey; }
        public void setEntityKey(String entityKey) { this.entityKey = entityKey; }
        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
        public String getPrimaryKey() { return primaryKey; }
        public void setPrimaryKey(String primaryKey) { this.primaryKey = primaryKey; }
        public String getDisplayName() { return displayName; }
        public void setDisplayName(String displayName) { this.displayName = displayName; }
        public String getReviewState() { return reviewState; }
        public void setReviewState(String reviewState) { this.reviewState = reviewState; }
        public String getConflictType() { return conflictType; }
        public void setConflictType(String conflictType) { this.conflictType = conflictType; }
        public Map<String, Object> getProperties() { return properties; }
        public void setProperties(Map<String, Object> properties) { this.properties = properties != null ? properties : new LinkedHashMap<>(); }
    }

    public static class GraphEdge {
        private String id;
        private Long recordId;
        private String edgeKey;
        private String type;
        private String source;
        private String target;
        private String sourceLabel;
        private String sourcePrimaryKey;
        private String targetLabel;
        private String targetPrimaryKey;
        private String reviewState;
        private String conflictType;
        private Map<String, Object> properties = new LinkedHashMap<>();

        public String getId() { return id; }
        public void setId(String id) { this.id = id; }
        public Long getRecordId() { return recordId; }
        public void setRecordId(Long recordId) { this.recordId = recordId; }
        public String getEdgeKey() { return edgeKey; }
        public void setEdgeKey(String edgeKey) { this.edgeKey = edgeKey; }
        public String getType() { return type; }
        public void setType(String type) { this.type = type; }
        public String getSource() { return source; }
        public void setSource(String source) { this.source = source; }
        public String getTarget() { return target; }
        public void setTarget(String target) { this.target = target; }
        public String getSourceLabel() { return sourceLabel; }
        public void setSourceLabel(String sourceLabel) { this.sourceLabel = sourceLabel; }
        public String getSourcePrimaryKey() { return sourcePrimaryKey; }
        public void setSourcePrimaryKey(String sourcePrimaryKey) { this.sourcePrimaryKey = sourcePrimaryKey; }
        public String getTargetLabel() { return targetLabel; }
        public void setTargetLabel(String targetLabel) { this.targetLabel = targetLabel; }
        public String getTargetPrimaryKey() { return targetPrimaryKey; }
        public void setTargetPrimaryKey(String targetPrimaryKey) { this.targetPrimaryKey = targetPrimaryKey; }
        public String getReviewState() { return reviewState; }
        public void setReviewState(String reviewState) { this.reviewState = reviewState; }
        public String getConflictType() { return conflictType; }
        public void setConflictType(String conflictType) { this.conflictType = conflictType; }
        public Map<String, Object> getProperties() { return properties; }
        public void setProperties(Map<String, Object> properties) { this.properties = properties != null ? properties : new LinkedHashMap<>(); }
    }

    public static class GraphPath {
        private String pathText;
        private List<String> nodeIds = new ArrayList<>();
        private List<String> edgeIds = new ArrayList<>();
        private List<String> nodeKeys = new ArrayList<>();
        private List<String> edgeKeys = new ArrayList<>();
        private int hops;

        public String getPathText() { return pathText; }
        public void setPathText(String pathText) { this.pathText = pathText; }
        public List<String> getNodeIds() { return nodeIds; }
        public void setNodeIds(List<String> nodeIds) { this.nodeIds = nodeIds; }
        public List<String> getEdgeIds() { return edgeIds; }
        public void setEdgeIds(List<String> edgeIds) { this.edgeIds = edgeIds; }
        public List<String> getNodeKeys() { return nodeKeys; }
        public void setNodeKeys(List<String> nodeKeys) { this.nodeKeys = nodeKeys; }
        public List<String> getEdgeKeys() { return edgeKeys; }
        public void setEdgeKeys(List<String> edgeKeys) { this.edgeKeys = edgeKeys; }
        public int getHops() { return hops; }
        public void setHops(int hops) { this.hops = hops; }
    }

    public static class VectorHit {
        private Long documentId;
        private String filename;
        private Long chunkId;
        private Integer chunkIndex;
        private Integer pageStart;
        private Integer lineStart;
        private Integer lineEnd;
        private double score;
        private String snippet;
        private String content;

        public Long getDocumentId() { return documentId; }
        public void setDocumentId(Long documentId) { this.documentId = documentId; }
        public String getFilename() { return filename; }
        public void setFilename(String filename) { this.filename = filename; }
        public Long getChunkId() { return chunkId; }
        public void setChunkId(Long chunkId) { this.chunkId = chunkId; }
        public Integer getChunkIndex() { return chunkIndex; }
        public void setChunkIndex(Integer chunkIndex) { this.chunkIndex = chunkIndex; }
        public Integer getPageStart() { return pageStart; }
        public void setPageStart(Integer pageStart) { this.pageStart = pageStart; }
        public Integer getLineStart() { return lineStart; }
        public void setLineStart(Integer lineStart) { this.lineStart = lineStart; }
        public Integer getLineEnd() { return lineEnd; }
        public void setLineEnd(Integer lineEnd) { this.lineEnd = lineEnd; }
        public double getScore() { return score; }
        public void setScore(double score) { this.score = score; }
        public String getSnippet() { return snippet; }
        public void setSnippet(String snippet) { this.snippet = snippet; }
        public String getContent() { return content; }
        public void setContent(String content) { this.content = content; }
    }
}
