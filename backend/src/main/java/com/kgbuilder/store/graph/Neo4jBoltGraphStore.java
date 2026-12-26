package com.kgbuilder.store.graph;

import com.fasterxml.jackson.core.type.TypeReference;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.config.KgProperties;
import com.kgbuilder.model.dto.GraphDataDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgExtractionRecord;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.Result;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.Value;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Path;
import org.neo4j.driver.types.Relationship;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Neo4j 5 Bolt 真库实现。
 * 所有节点统一具备 :KgNode + 业务标签，并以 projectId + entityKey 实现严格多项目隔离与幂等 MERGE。
 */
@Primary
@Component("neo4jBoltGraphStore")
public class Neo4jBoltGraphStore implements GraphStore {

    private static final Logger log = LoggerFactory.getLogger(Neo4jBoltGraphStore.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final Driver driver;
    private final KgProperties properties;

    public Neo4jBoltGraphStore(Driver driver, KgProperties properties) {
        this.driver = driver;
        this.properties = properties;
    }

    @Override
    public String storeType() {
        return "NEO4J";
    }

    @Override
    public SchemaApplyResult applySchema(Long projectId, KgSchemaDto schema, String applyMode) {
        int constraints = 0;
        int indexes = 0;
        boolean cleared = false;
        try (Session session = openSession()) {
            // 1. 社区版兼容索引与唯一约束（单属性约束 + 复合索引）
            session.run("CREATE INDEX kg_node_project_key_idx IF NOT EXISTS FOR (n:KgNode) ON (n.projectId, n.entityKey)").consume();
            indexes++;
            session.run("CREATE CONSTRAINT kg_node_global_key_uk IF NOT EXISTS FOR (n:KgNode) REQUIRE n.globalKey IS UNIQUE").consume();
            constraints++;

            if ("REPLACE".equalsIgnoreCase(applyMode)) {
                session.run("MATCH (n:KgNode {projectId: $pid}) DETACH DELETE n", Map.of("pid", projectId)).consume();
                cleared = true;
            }

            if (schema != null && schema.getEntityTypes() != null) {
                for (KgSchemaDto.EntityTypeDef et : schema.getEntityTypes()) {
                    String safeLabel = sanitizeIdentifier(et.getLabel(), "Entity");
                    String idxName = "kg_lbl_" + safeLabel.toLowerCase(Locale.ROOT) + "_idx";
                    session.run("CREATE INDEX " + idxName + " IF NOT EXISTS FOR (n:`" + safeLabel + "`) ON (n.projectId, n.primaryKey)").consume();
                    indexes++;
                }
            }
        }
        return new SchemaApplyResult(constraints, indexes, cleared);
    }

    @Override
    public ExistingGraphSnapshot inspectExistingRecords(Long projectId, List<KgExtractionRecord> candidates) {
        Set<String> existingEntities = new HashSet<>();
        Set<String> existingEdges = new HashSet<>();
        if (candidates == null || candidates.isEmpty()) {
            return new ExistingGraphSnapshot(existingEntities, existingEdges);
        }
        try (Session session = openSession()) {
            Result nodeRes = session.run(
                    "MATCH (n:KgNode {projectId: $pid}) RETURN n.entityKey AS ek",
                    Map.of("pid", projectId)
            );
            while (nodeRes.hasNext()) {
                Value v = nodeRes.next().get("ek");
                if (!v.isNull()) {
                    existingEntities.add(v.asString());
                }
            }
            Result edgeRes = session.run(
                    "MATCH (:KgNode {projectId: $pid})-[r {projectId: $pid}]->(:KgNode {projectId: $pid}) RETURN r.edgeKey AS ek",
                    Map.of("pid", projectId)
            );
            while (edgeRes.hasNext()) {
                Value v = edgeRes.next().get("ek");
                if (!v.isNull()) {
                    existingEdges.add(v.asString());
                }
            }
        } catch (Exception ex) {
            log.warn("Inspect existing Neo4j records failed for project {}: {}", projectId, ex.getMessage());
        }
        return new ExistingGraphSnapshot(existingEntities, existingEdges);
    }

    @Override
    public ImportResult upsertVerticesAndEdges(Long projectId, List<KgExtractionRecord> records) {
        long start = System.currentTimeMillis();
        int createdEntities = 0;
        int updatedEntities = 0;
        int createdRels = 0;
        int updatedRels = 0;
        int skipped = 0;

        Map<String, List<Map<String, Object>>> entitiesByLabel = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> relsByType = new LinkedHashMap<>();

        for (KgExtractionRecord rec : records) {
            if ("SKIP".equalsIgnoreCase(rec.getImportAction()) || "SKIPPED".equalsIgnoreCase(rec.getReviewState())) {
                skipped++;
                continue;
            }
            Map<String, Object> props = sanitizeProps(JsonUtils.fromJson(rec.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>()));
            if (rec.getQualityReviewReason() != null && !rec.getQualityReviewReason().isBlank()) {
                props.put("reviewNote", rec.getQualityReviewReason());
            }

            if ("ENTITY".equalsIgnoreCase(rec.getKind())) {
                String safeLabel = sanitizeIdentifier(rec.getLabel(), "Entity");
                String entityKey = buildEntityKey(safeLabel, rec.getPrimaryKey());
                String globalKey = projectId + "::" + entityKey;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("globalKey", globalKey);
                row.put("entityKey", entityKey);
                row.put("label", safeLabel);
                row.put("primaryKey", rec.getPrimaryKey());
                row.put("props", props);
                entitiesByLabel.computeIfAbsent(safeLabel, k -> new ArrayList<>()).add(row);
            } else if ("RELATIONSHIP".equalsIgnoreCase(rec.getKind())) {
                String safeType = sanitizeIdentifier(rec.getLabel(), "RELATED_TO").toUpperCase(Locale.ROOT);
                String srcLabel = sanitizeIdentifier(rec.getSourceLabel(), "Entity");
                String tgtLabel = sanitizeIdentifier(rec.getTargetLabel(), "Entity");
                String srcKey = buildEntityKey(srcLabel, rec.getSourcePrimaryKey());
                String tgtKey = buildEntityKey(tgtLabel, rec.getTargetPrimaryKey());
                String edgeKey = buildEdgeKey(srcKey, safeType, tgtKey);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("srcGlobalKey", projectId + "::" + srcKey);
                row.put("tgtGlobalKey", projectId + "::" + tgtKey);
                row.put("edgeKey", edgeKey);
                row.put("relType", safeType);
                row.put("props", props);
                relsByType.computeIfAbsent(safeType, k -> new ArrayList<>()).add(row);
            }
        }

        try (Session session = openSession()) {
            // 1. 先批量 UNWIND MERGE 实体节点
            for (Map.Entry<String, List<Map<String, Object>>> entry : entitiesByLabel.entrySet()) {
                String label = entry.getKey();
                String cypher = """
                        UNWIND $rows AS row
                        MERGE (n:KgNode:`%s` {globalKey: row.globalKey})
                        ON CREATE SET
                            n.projectId = $pid,
                            n.entityKey = row.entityKey,
                            n.label = row.label,
                            n.primaryKey = row.primaryKey,
                            n += row.props,
                            n._createdNow = true
                        ON MATCH SET
                            n.projectId = $pid,
                            n.entityKey = row.entityKey,
                            n.label = row.label,
                            n.primaryKey = row.primaryKey,
                            n += row.props,
                            n._createdNow = false
                        WITH n, n._createdNow AS createdNow
                        REMOVE n._createdNow
                        RETURN sum(CASE WHEN createdNow THEN 1 ELSE 0 END) AS createdCnt,
                               sum(CASE WHEN createdNow THEN 0 ELSE 1 END) AS updatedCnt
                        """.formatted(label);
                Record r = session.run(cypher, Map.of("pid", projectId, "rows", entry.getValue())).single();
                createdEntities += r.get("createdCnt").asInt(0);
                updatedEntities += r.get("updatedCnt").asInt(0);
            }

            // 2. 再批量 UNWIND MERGE 关系边
            for (Map.Entry<String, List<Map<String, Object>>> entry : relsByType.entrySet()) {
                String relType = entry.getKey();
                String cypher = """
                        UNWIND $rows AS row
                        MATCH (s:KgNode {globalKey: row.srcGlobalKey})
                        MATCH (t:KgNode {globalKey: row.tgtGlobalKey})
                        MERGE (s)-[r:`%s` {edgeKey: row.edgeKey, projectId: $pid}]->(t)
                        ON CREATE SET
                            r += row.props,
                            r._createdNow = true
                        ON MATCH SET
                            r += row.props,
                            r._createdNow = false
                        WITH r, r._createdNow AS createdNow
                        REMOVE r._createdNow
                        RETURN sum(CASE WHEN createdNow THEN 1 ELSE 0 END) AS createdCnt,
                               sum(CASE WHEN createdNow THEN 0 ELSE 1 END) AS updatedCnt
                        """.formatted(relType);
                Record r = session.run(cypher, Map.of("pid", projectId, "rows", entry.getValue())).single();
                int c = r.get("createdCnt").asInt(0);
                int u = r.get("updatedCnt").asInt(0);
                createdRels += c;
                updatedRels += u;
                int unmatched = entry.getValue().size() - (c + u);
                if (unmatched > 0) {
                    skipped += unmatched;
                }
            }
        }

        return new ImportResult(
                createdEntities,
                updatedEntities,
                createdRels,
                updatedRels,
                skipped,
                System.currentTimeMillis() - start
        );
    }

    @Override
    public GraphOverviewResult getGraphOverview(Long projectId, int limit) {
        int safeLimit = Math.max(10, Math.min(limit, 500));
        Map<String, GraphDataDto.GraphNode> nodeMap = new LinkedHashMap<>();
        Map<String, GraphDataDto.GraphEdge> edgeMap = new LinkedHashMap<>();
        Map<String, Integer> labelCounts = new LinkedHashMap<>();
        Map<String, Integer> relTypeCounts = new LinkedHashMap<>();

        try (Session session = openSession()) {
            Result nRes = session.run(
                    "MATCH (n:KgNode {projectId: $pid}) RETURN n LIMIT $lim",
                    Map.of("pid", projectId, "lim", safeLimit)
            );
            while (nRes.hasNext()) {
                Node node = nRes.next().get("n").asNode();
                GraphDataDto.GraphNode dto = toGraphNode(node);
                nodeMap.put(dto.getId(), dto);
                labelCounts.merge(dto.getLabel(), 1, Integer::sum);
            }

            Result eRes = session.run(
                    """
                    MATCH (s:KgNode {projectId: $pid})-[r {projectId: $pid}]->(t:KgNode {projectId: $pid})
                    RETURN s, r, t LIMIT $lim
                    """,
                    Map.of("pid", projectId, "lim", safeLimit * 2)
            );
            while (eRes.hasNext()) {
                Record rec = eRes.next();
                Node s = rec.get("s").asNode();
                Node t = rec.get("t").asNode();
                Relationship r = rec.get("r").asRelationship();
                GraphDataDto.GraphNode sn = toGraphNode(s);
                GraphDataDto.GraphNode tn = toGraphNode(t);
                nodeMap.putIfAbsent(sn.getId(), sn);
                nodeMap.putIfAbsent(tn.getId(), tn);
                GraphDataDto.GraphEdge edge = toGraphEdge(sn, tn, r);
                edgeMap.put(edge.getId(), edge);
                relTypeCounts.merge(edge.getType(), 1, Integer::sum);
            }
        }
        return new GraphOverviewResult(
                nodeMap.size(),
                edgeMap.size(),
                labelCounts,
                relTypeCounts,
                new ArrayList<>(nodeMap.values()),
                new ArrayList<>(edgeMap.values())
        );
    }

    @Override
    public GraphExpandResult expandSubgraph(Long projectId, String nodeId, int hops) {
        int safeHops = Math.max(1, Math.min(hops, 2));
        Map<String, GraphDataDto.GraphNode> nodeMap = new LinkedHashMap<>();
        Map<String, GraphDataDto.GraphEdge> edgeMap = new LinkedHashMap<>();

        try (Session session = openSession()) {
            String cypher = """
                    MATCH (c:KgNode {projectId: $pid})
                    WHERE c.entityKey = $nid OR c.primaryKey = $nid
                    OPTIONAL MATCH p = (c)-[r*1..%d]-(m:KgNode {projectId: $pid})
                    RETURN c, nodes(p) AS ns, relationships(p) AS rs
                    LIMIT 120
                    """.formatted(safeHops);
            Result res = session.run(cypher, Map.of("pid", projectId, "nid", nodeId));
            Map<String, GraphDataDto.GraphNode> byElementId = new LinkedHashMap<>();
            while (res.hasNext()) {
                Record rec = res.next();
                Node center = rec.get("c").asNode();
                GraphDataDto.GraphNode centerDto = toGraphNode(center);
                nodeMap.putIfAbsent(centerDto.getId(), centerDto);
                byElementId.put(center.elementId(), centerDto);

                if (!rec.get("ns").isNull()) {
                    for (Value nv : rec.get("ns").values()) {
                        Node n = nv.asNode();
                        GraphDataDto.GraphNode dto = toGraphNode(n);
                        nodeMap.putIfAbsent(dto.getId(), dto);
                        byElementId.put(n.elementId(), dto);
                    }
                }
                if (!rec.get("rs").isNull()) {
                    for (Value rv : rec.get("rs").values()) {
                        Relationship rel = rv.asRelationship();
                        GraphDataDto.GraphNode sn = byElementId.get(rel.startNodeElementId());
                        GraphDataDto.GraphNode tn = byElementId.get(rel.endNodeElementId());
                        if (sn != null && tn != null) {
                            GraphDataDto.GraphEdge edge = toGraphEdge(sn, tn, rel);
                            edgeMap.putIfAbsent(edge.getId(), edge);
                        }
                    }
                }
            }
        }
        return new GraphExpandResult(nodeId, safeHops, new ArrayList<>(nodeMap.values()), new ArrayList<>(edgeMap.values()));
    }

    @Override
    public List<GraphDataDto.GraphPath> queryMultiHopPaths(Long projectId, List<String> keywords, int maxHops, int limit) {
        int safeHops = Math.max(1, Math.min(maxHops, 4));
        int safeLimit = Math.max(1, Math.min(limit, 24));
        List<String> cleanKeywords = keywords == null ? List.of() : keywords.stream()
                .filter(k -> k != null && !k.isBlank())
                .map(k -> k.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();

        List<GraphDataDto.GraphPath> paths = new ArrayList<>();
        Set<String> seenPathTexts = new LinkedHashSet<>();

        try (Session session = openSession()) {
            // 1. 先定位与关键词匹配的种子节点
            String seedCypher = """
                    MATCH (n:KgNode {projectId: $pid})
                    WHERE size($kws) = 0 OR any(kw IN $kws WHERE
                        toLower(coalesce(n.primaryKey, '')) CONTAINS kw
                        OR toLower(coalesce(n.label, '')) CONTAINS kw
                        OR any(k IN keys(n) WHERE toLower(toString(n[k])) CONTAINS kw)
                    )
                    RETURN n.entityKey AS ek
                    LIMIT 12
                    """;
            List<String> seedKeys = new ArrayList<>();
            Result seedRes = session.run(seedCypher, Map.of("pid", projectId, "kws", cleanKeywords));
            while (seedRes.hasNext()) {
                Value v = seedRes.next().get("ek");
                if (!v.isNull()) {
                    seedKeys.add(v.asString());
                }
            }
            if (seedKeys.isEmpty()) {
                return paths;
            }

            // 2. 沿种子节点执行 1..maxHops 多跳路径查询
            String pathCypher = """
                    MATCH (seed:KgNode {projectId: $pid})
                    WHERE seed.entityKey IN $seeds
                    MATCH p = (seed)-[*1..%d]-(target:KgNode {projectId: $pid})
                    WHERE seed <> target
                    RETURN p
                    ORDER BY length(p) DESC
                    LIMIT $lim
                    """.formatted(safeHops);
            Result pRes = session.run(pathCypher, Map.of("pid", projectId, "seeds", seedKeys, "lim", safeLimit * 3));
            while (pRes.hasNext() && paths.size() < safeLimit) {
                Path path = pRes.next().get("p").asPath();
                GraphDataDto.GraphPath dto = convertPath(path);
                if (dto != null && seenPathTexts.add(dto.getPathText())) {
                    paths.add(dto);
                }
            }
        } catch (Exception ex) {
            log.warn("Neo4j multi-hop query failed for project {}: {}", projectId, ex.getMessage());
        }
        return paths;
    }

    @Override
    public void deleteProjectGraph(Long projectId) {
        try (Session session = openSession()) {
            session.run("MATCH (n:KgNode {projectId: $pid}) DETACH DELETE n", Map.of("pid", projectId)).consume();
        }
    }

    @Override
    public Map<String, Object> getStoreMetrics(Long projectId) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("storeType", "NEO4J");
        metrics.put("uri", properties.getNeo4j().getUri());
        metrics.put("database", properties.getNeo4j().getDatabase());
        metrics.put("browserUrl", "http://localhost:7474");
        try (Session session = openSession()) {
            int ok = session.run("RETURN 1 AS ok").single().get("ok").asInt();
            long nodeCount;
            long edgeCount;
            if (projectId != null) {
                nodeCount = session.run(
                        "MATCH (n:KgNode {projectId: $pid}) RETURN count(n) AS c",
                        Map.of("pid", projectId)
                ).single().get("c").asLong(0);
                edgeCount = session.run(
                        "MATCH (:KgNode {projectId: $pid})-[r {projectId: $pid}]->(:KgNode {projectId: $pid}) RETURN count(r) AS c",
                        Map.of("pid", projectId)
                ).single().get("c").asLong(0);
            } else {
                nodeCount = session.run("MATCH (n:KgNode) RETURN count(n) AS c").single().get("c").asLong(0);
                edgeCount = session.run("MATCH (:KgNode)-[r]->(:KgNode) RETURN count(r) AS c").single().get("c").asLong(0);
            }
            long constraintCount = session.run("SHOW CONSTRAINTS YIELD name RETURN count(name) AS c").single().get("c").asLong(0);
            long indexCount = session.run("SHOW INDEXES YIELD name RETURN count(name) AS c").single().get("c").asLong(0);
            boolean isUp = ok == 1;
            metrics.put("status", isUp ? "UP" : "DOWN");
            metrics.put("connected", isUp);
            metrics.put("nodeCount", nodeCount);
            metrics.put("edgeCount", edgeCount);
            metrics.put("constraintCount", constraintCount);
            metrics.put("indexCount", indexCount);
        } catch (Exception ex) {
            metrics.put("status", "DOWN");
            metrics.put("connected", false);
            metrics.put("nodeCount", 0);
            metrics.put("edgeCount", 0);
            metrics.put("constraintCount", 0);
            metrics.put("error", ex.getMessage());
        }
        return metrics;
    }

    public static String buildEntityKey(String label, String primaryKey) {
        return sanitizeIdentifier(label, "Entity") + "::" + (primaryKey == null ? "" : primaryKey.trim());
    }

    public static String buildEdgeKey(String srcKey, String relType, String tgtKey) {
        return srcKey + "|" + sanitizeIdentifier(relType, "RELATED_TO").toUpperCase(Locale.ROOT) + "|" + tgtKey;
    }

    public static String sanitizeIdentifier(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String cleaned = raw.trim().replaceAll("[^A-Za-z0-9_]", "_");
        if (cleaned.isEmpty() || Character.isDigit(cleaned.charAt(0))) {
            cleaned = fallback + "_" + cleaned;
        }
        return cleaned;
    }

    private Session openSession() {
        return driver.session(SessionConfig.forDatabase(properties.getNeo4j().getDatabase()));
    }

    private Map<String, Object> sanitizeProps(Map<String, Object> raw) {
        Map<String, Object> clean = new LinkedHashMap<>();
        if (raw == null) {
            return clean;
        }
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (k == null || k.isBlank() || v == null) {
                continue;
            }
            if (k.equals("projectId") || k.equals("globalKey") || k.equals("entityKey") || k.equals("edgeKey")) {
                continue;
            }
            if (v instanceof String || v instanceof Number || v instanceof Boolean) {
                clean.put(k, v);
            } else {
                clean.put(k, JsonUtils.toJson(v));
            }
        }
        return clean;
    }

    private GraphDataDto.GraphNode toGraphNode(Node node) {
        GraphDataDto.GraphNode dto = new GraphDataDto.GraphNode();
        String label = node.get("label").isNull() ? "Entity" : node.get("label").asString();
        String pk = node.get("primaryKey").isNull() ? node.elementId() : node.get("primaryKey").asString();
        String ek = node.get("entityKey").isNull() ? buildEntityKey(label, pk) : node.get("entityKey").asString();
        dto.setId(ek);
        dto.setEntityKey(ek);
        dto.setLabel(label);
        dto.setPrimaryKey(pk);
        dto.setDisplayName(pk);
        Map<String, Object> props = new LinkedHashMap<>();
        for (String key : node.keys()) {
            if (!key.equals("projectId") && !key.equals("globalKey") && !key.equals("entityKey") && !key.equals("label")) {
                props.put(key, node.get(key).asObject());
            }
        }
        dto.setProperties(props);
        return dto;
    }

    private GraphDataDto.GraphEdge toGraphEdge(GraphDataDto.GraphNode s, GraphDataDto.GraphNode t, Relationship rel) {
        GraphDataDto.GraphEdge dto = new GraphDataDto.GraphEdge();
        String ek = rel.get("edgeKey").isNull() ? buildEdgeKey(s.getEntityKey(), rel.type(), t.getEntityKey()) : rel.get("edgeKey").asString();
        dto.setId(ek);
        dto.setEdgeKey(ek);
        dto.setType(rel.type());
        dto.setSource(s.getId());
        dto.setTarget(t.getId());
        dto.setSourceLabel(s.getLabel());
        dto.setSourcePrimaryKey(s.getPrimaryKey());
        dto.setTargetLabel(t.getLabel());
        dto.setTargetPrimaryKey(t.getPrimaryKey());
        Map<String, Object> props = new LinkedHashMap<>();
        for (String key : rel.keys()) {
            if (!key.equals("projectId") && !key.equals("edgeKey")) {
                props.put(key, rel.get(key).asObject());
            }
        }
        dto.setProperties(props);
        return dto;
    }

    private GraphDataDto.GraphPath convertPath(Path path) {
        if (path == null || path.length() == 0) {
            return null;
        }
        GraphDataDto.GraphPath dto = new GraphDataDto.GraphPath();
        dto.setHops(path.length());

        List<Node> nodes = new ArrayList<>();
        path.nodes().forEach(nodes::add);
        List<Relationship> rels = new ArrayList<>();
        path.relationships().forEach(rels::add);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nodes.size(); i++) {
            GraphDataDto.GraphNode n = toGraphNode(nodes.get(i));
            dto.getNodeIds().add(n.getId());
            dto.getNodeKeys().add(n.getEntityKey());
            sb.append('(').append(n.getLabel()).append(':').append(n.getPrimaryKey()).append(')');
            if (i < rels.size()) {
                Relationship r = rels.get(i);
                Node cur = nodes.get(i);
                Node next = nodes.get(i + 1);
                boolean forward = r.startNodeElementId().equals(cur.elementId());
                GraphDataDto.GraphNode sn = toGraphNode(forward ? cur : next);
                GraphDataDto.GraphNode tn = toGraphNode(forward ? next : cur);
                String edgeKey = r.get("edgeKey").isNull()
                        ? buildEdgeKey(sn.getEntityKey(), r.type(), tn.getEntityKey())
                        : r.get("edgeKey").asString();
                dto.getEdgeIds().add(edgeKey);
                dto.getEdgeKeys().add(edgeKey);
                if (forward) {
                    sb.append("-[").append(r.type()).append("]->");
                } else {
                    sb.append("<-[").append(r.type()).append("]-");
                }
            }
        }
        dto.setPathText(sb.toString());
        return dto;
    }
}
