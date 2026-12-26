package com.kgbuilder.model.dto;

public class ExtractionProfileDto {

    private boolean strictSchemaMode = true;
    private boolean enableDerivedRelations = true;
    private String dedupStrategy = "BY_LABEL_AND_PRIMARY_KEY";
    private String conflictPolicy = "MARK_CONFLICT";
    private int chunkSize = 900;
    private int chunkOverlap = 150;
    private int maxEntitiesPerChunk = 30;
    private String customInstructions = "保留数值及物理单位（如 MW、MWh、kV、MVA、Hz、ms），跨文档同名实体按标准名称归并，数值口径差异标记为冲突。";

    public boolean isStrictSchemaMode() { return strictSchemaMode; }
    public void setStrictSchemaMode(boolean strictSchemaMode) { this.strictSchemaMode = strictSchemaMode; }
    public boolean isEnableDerivedRelations() { return enableDerivedRelations; }
    public void setEnableDerivedRelations(boolean enableDerivedRelations) { this.enableDerivedRelations = enableDerivedRelations; }
    public String getDedupStrategy() { return dedupStrategy; }
    public void setDedupStrategy(String dedupStrategy) { this.dedupStrategy = dedupStrategy; }
    public String getConflictPolicy() { return conflictPolicy; }
    public void setConflictPolicy(String conflictPolicy) { this.conflictPolicy = conflictPolicy; }
    public int getChunkSize() { return chunkSize; }
    public void setChunkSize(int chunkSize) { this.chunkSize = chunkSize; }
    public int getChunkOverlap() { return chunkOverlap; }
    public void setChunkOverlap(int chunkOverlap) { this.chunkOverlap = chunkOverlap; }
    public int getMaxEntitiesPerChunk() { return maxEntitiesPerChunk; }
    public void setMaxEntitiesPerChunk(int maxEntitiesPerChunk) { this.maxEntitiesPerChunk = maxEntitiesPerChunk; }
    public String getCustomInstructions() { return customInstructions; }
    public void setCustomInstructions(String customInstructions) { this.customInstructions = customInstructions; }
}
