package com.kgbuilder.store.graph;

import com.kgbuilder.model.dto.GraphDataDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgExtractionRecord;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 图数据库统一存储 SPI（支持 Neo4j 5 默认实现与 TuGraph Bolt 策略扩展）。
 */
public interface GraphStore {

    String storeType();

    SchemaApplyResult applySchema(Long projectId, KgSchemaDto schema, String applyMode);

    ExistingGraphSnapshot inspectExistingRecords(Long projectId, List<KgExtractionRecord> candidates);

    ImportResult upsertVerticesAndEdges(Long projectId, List<KgExtractionRecord> records);

    GraphOverviewResult getGraphOverview(Long projectId, int limit);

    GraphExpandResult expandSubgraph(Long projectId, String nodeId, int hops);

    List<GraphDataDto.GraphPath> queryMultiHopPaths(Long projectId, List<String> keywords, int maxHops, int limit);

    void deleteProjectGraph(Long projectId);

    Map<String, Object> getStoreMetrics(Long projectId);

    record SchemaApplyResult(int constraintsCreated, int indexesCreated, boolean clearedProjectGraph) {}

    record ExistingGraphSnapshot(Set<String> existingEntityKeys, Set<String> existingEdgeKeys) {}

    record ImportResult(
            int createdEntityCount,
            int updatedEntityCount,
            int createdRelationshipCount,
            int updatedRelationshipCount,
            int skippedCount,
            long durationMs
    ) {
        public Map<String, Object> toSummaryMap() {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("createdEntityCount", createdEntityCount);
            m.put("updatedEntityCount", updatedEntityCount);
            m.put("createdRelationshipCount", createdRelationshipCount);
            m.put("updatedRelationshipCount", updatedRelationshipCount);
            m.put("entitiesCreated", createdEntityCount);
            m.put("entitiesUpdated", updatedEntityCount);
            m.put("relationsCreated", createdRelationshipCount);
            m.put("relationsUpdated", updatedRelationshipCount);
            m.put("skippedCount", skippedCount);
            m.put("durationMs", durationMs);
            return m;
        }
    }

    record GraphOverviewResult(
            int nodeCount,
            int edgeCount,
            Map<String, Integer> labelCounts,
            Map<String, Integer> relTypeCounts,
            List<GraphDataDto.GraphNode> nodes,
            List<GraphDataDto.GraphEdge> edges
    ) {}

    record GraphExpandResult(
            String centerNodeId,
            int hops,
            List<GraphDataDto.GraphNode> nodes,
            List<GraphDataDto.GraphEdge> edges
    ) {}
}
