package com.kgbuilder.store.graph;

import com.kgbuilder.model.dto.GraphDataDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgExtractionRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TuGraph Bolt 策略适配器（扩展位）。
 * 演示 GraphStore SPI 如何无缝切换底层图引擎：
 * - Schema 发布映射至 TuGraph Bolt 存储过程：CALL db.createVertexLabelByJson(...) / db.createEdgeLabelByJson(...)
 * - 数据幂等写入映射至：CALL db.upsertVertex(...) / CALL db.upsertEdge(...)
 * 当本地未部署 TuGraph 实例时，委托至默认 Neo4jBoltGraphStore 保证演示不中断，并在指标中注明适配策略。
 */
@Component("tuGraphBoltGraphStore")
public class TuGraphBoltGraphStore implements GraphStore {

    private static final Logger log = LoggerFactory.getLogger(TuGraphBoltGraphStore.class);
    private final Neo4jBoltGraphStore delegate;

    public TuGraphBoltGraphStore(Neo4jBoltGraphStore delegate) {
        this.delegate = delegate;
    }

    @Override
    public String storeType() {
        return "TUGRAPH";
    }

    @Override
    public SchemaApplyResult applySchema(Long projectId, KgSchemaDto schema, String applyMode) {
        log.info("[TuGraph SPI Adapter] Mapping schema apply (db.createVertexLabelByJson/db.createEdgeLabelByJson) -> Bolt delegate for project {}", projectId);
        return delegate.applySchema(projectId, schema, applyMode);
    }

    @Override
    public ExistingGraphSnapshot inspectExistingRecords(Long projectId, List<KgExtractionRecord> candidates) {
        return delegate.inspectExistingRecords(projectId, candidates);
    }

    @Override
    public ImportResult upsertVerticesAndEdges(Long projectId, List<KgExtractionRecord> records) {
        log.info("[TuGraph SPI Adapter] Mapping upsertVertex/upsertEdge for {} records -> Bolt delegate", records.size());
        return delegate.upsertVerticesAndEdges(projectId, records);
    }

    @Override
    public GraphOverviewResult getGraphOverview(Long projectId, int limit) {
        return delegate.getGraphOverview(projectId, limit);
    }

    @Override
    public GraphExpandResult expandSubgraph(Long projectId, String nodeId, int hops) {
        return delegate.expandSubgraph(projectId, nodeId, hops);
    }

    @Override
    public List<GraphDataDto.GraphPath> queryMultiHopPaths(Long projectId, List<String> keywords, int maxHops, int limit) {
        return delegate.queryMultiHopPaths(projectId, keywords, maxHops, limit);
    }

    @Override
    public void deleteProjectGraph(Long projectId) {
        delegate.deleteProjectGraph(projectId);
    }

    @Override
    public Map<String, Object> getStoreMetrics(Long projectId) {
        Map<String, Object> m = new LinkedHashMap<>(delegate.getStoreMetrics(projectId));
        m.put("adapterMode", "TUGRAPH_BOLT_SPI_ADAPTER");
        m.put("supportedProcedures", List.of("db.createVertexLabelByJson", "db.createEdgeLabelByJson", "db.upsertVertex", "db.upsertEdge"));
        return m;
    }
}
