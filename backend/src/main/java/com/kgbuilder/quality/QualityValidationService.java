package com.kgbuilder.quality;

import com.fasterxml.jackson.core.type.TypeReference;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgExtractionRecord;
import com.kgbuilder.store.graph.GraphStore;
import com.kgbuilder.store.graph.Neo4jBoltGraphStore;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 确定性图谱数据质量校验与批量治理引擎（服务于 QualityCriticAgent 与断点 2 人工核对）。
 */
@Service
public class QualityValidationService {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<List<String>> LIST_STR_TYPE = new TypeReference<>() {};

    public ValidationSummary evaluateAll(
            KgSchemaDto schema,
            List<KgExtractionRecord> records,
            GraphStore.ExistingGraphSnapshot existingSnapshot
    ) {
        Map<String, KgSchemaDto.EntityTypeDef> entitySchemaMap = new HashMap<>();
        if (schema != null && schema.getEntityTypes() != null) {
            for (KgSchemaDto.EntityTypeDef et : schema.getEntityTypes()) {
                if (et.getLabel() != null) {
                    entitySchemaMap.put(et.getLabel(), et);
                }
            }
        }
        Map<String, KgSchemaDto.RelationTypeDef> relSchemaMap = new HashMap<>();
        if (schema != null && schema.getRelationTypes() != null) {
            for (KgSchemaDto.RelationTypeDef rt : schema.getRelationTypes()) {
                if (rt.getType() != null) {
                    relSchemaMap.put(rt.getType().toUpperCase(), rt);
                }
            }
        }

        Set<String> existingEntities = existingSnapshot != null ? existingSnapshot.existingEntityKeys() : Set.of();
        Set<String> existingEdges = existingSnapshot != null ? existingSnapshot.existingEdgeKeys() : Set.of();

        // 统计批内候选实体键与重复计数
        Map<String, Integer> entityKeyCounts = new HashMap<>();
        Set<String> activeCandidateEntityKeys = new HashSet<>();
        for (KgExtractionRecord rec : records) {
            if ("ENTITY".equalsIgnoreCase(rec.getKind())
                    && !"SKIP".equalsIgnoreCase(rec.getImportAction())
                    && !"SKIPPED".equalsIgnoreCase(rec.getReviewState())) {
                String ek = Neo4jBoltGraphStore.buildEntityKey(rec.getLabel(), rec.getPrimaryKey());
                entityKeyCounts.merge(ek, 1, Integer::sum);
                if (rec.getPrimaryKey() != null && !rec.getPrimaryKey().isBlank()) {
                    activeCandidateEntityKeys.add(ek);
                }
            }
        }

        Map<String, Integer> stateCounts = initStateCounts();
        int blockingCount = 0;
        int warningCount = 0;

        for (KgExtractionRecord rec : records) {
            if ("SKIP".equalsIgnoreCase(rec.getImportAction())) {
                rec.setReviewState("SKIPPED");
                rec.setValidationErrorsJson("[]");
                stateCounts.merge("SKIPPED", 1, Integer::sum);
                continue;
            }

            List<String> errors = new ArrayList<>();
            String conflictType = "NONE";
            String reviewState = "READY";
            Map<String, Object> props = JsonUtils.fromJson(rec.getPropertiesJson(), MAP_TYPE, new LinkedHashMap<>());
            boolean reviewed = Boolean.TRUE.equals(rec.getQualityReviewed());

            if ("ENTITY".equalsIgnoreCase(rec.getKind())) {
                if (rec.getLabel() == null || rec.getLabel().isBlank()) {
                    errors.add("实体缺少类型标签（label）");
                }
                if (rec.getPrimaryKey() == null || rec.getPrimaryKey().isBlank()) {
                    errors.add("实体缺少主键值（primaryKey）");
                }
                KgSchemaDto.EntityTypeDef etDef = entitySchemaMap.get(rec.getLabel());
                if (etDef != null && etDef.getProperties() != null) {
                    for (KgSchemaDto.PropertyDef pd : etDef.getProperties()) {
                        if (pd.isRequired() && !pd.getName().equals(etDef.getPrimaryKey())) {
                            Object val = props.get(pd.getName());
                            if (val == null || String.valueOf(val).isBlank()) {
                                errors.add("缺少必填属性：" + pd.getName());
                            }
                        }
                    }
                }

                String ek = Neo4jBoltGraphStore.buildEntityKey(rec.getLabel(), rec.getPrimaryKey());
                boolean hasMultiValueConflict = props.containsKey("_conflicts") && !reviewed;
                boolean isDuplicate = entityKeyCounts.getOrDefault(ek, 0) > 1 && !reviewed;
                boolean existsInGraph = existingEntities.contains(ek);

                if (!errors.isEmpty()) {
                    reviewState = "ERROR";
                    conflictType = "SCHEMA_VIOLATION";
                } else if (hasMultiValueConflict) {
                    reviewState = "CONFLICT";
                    conflictType = "MULTI_VALUE_CONFLICT";
                    errors.add(buildMultiValueConflictMessage(props));
                    if (rec.getImportAction() == null || rec.getImportAction().isBlank()) {
                        rec.setImportAction("UPDATE");
                    }
                } else if (isDuplicate) {
                    reviewState = "CONFLICT";
                    conflictType = "DUPLICATE_IN_BATCH";
                    errors.add("当前批次存在重复实体键：" + ek + "，建议执行批内去重（DEDUPLICATE）");
                } else if (existsInGraph && !reviewed) {
                    reviewState = "CONFLICT";
                    conflictType = "EXISTS_IN_GRAPH";
                    errors.add("Neo4j 图库中已存在同主键实体：" + ek + "，请确认覆盖更新或跳过");
                    rec.setImportAction("UPDATE");
                } else if ("DERIVED".equalsIgnoreCase(rec.getGenerationMode()) && !reviewed) {
                    reviewState = "DERIVED";
                } else {
                    reviewState = "READY";
                    if (rec.getImportAction() == null || rec.getImportAction().isBlank()) {
                        rec.setImportAction(existsInGraph ? "UPDATE" : "INSERT");
                    }
                }

                rec.setQualityFingerprint(JsonUtils.sha256(
                        "E|" + ek + "|" + conflictType + "|" + JsonUtils.toJson(props)
                ));
            } else {
                // RELATIONSHIP
                if (rec.getLabel() == null || rec.getLabel().isBlank()) {
                    errors.add("关系缺少类型（label）");
                }
                if (rec.getSourcePrimaryKey() == null || rec.getSourcePrimaryKey().isBlank()
                        || rec.getTargetPrimaryKey() == null || rec.getTargetPrimaryKey().isBlank()) {
                    errors.add("关系起点或终点主键不能为空");
                }
                String srcKey = Neo4jBoltGraphStore.buildEntityKey(rec.getSourceLabel(), rec.getSourcePrimaryKey());
                String tgtKey = Neo4jBoltGraphStore.buildEntityKey(rec.getTargetLabel(), rec.getTargetPrimaryKey());
                boolean srcExists = activeCandidateEntityKeys.contains(srcKey) || existingEntities.contains(srcKey);
                boolean tgtExists = activeCandidateEntityKeys.contains(tgtKey) || existingEntities.contains(tgtKey);
                String edgeKey = Neo4jBoltGraphStore.buildEdgeKey(srcKey, rec.getLabel(), tgtKey);
                boolean existsInGraph = existingEdges.contains(edgeKey);

                if (!errors.isEmpty()) {
                    reviewState = "ERROR";
                    conflictType = "SCHEMA_VIOLATION";
                } else if (!srcExists || !tgtExists) {
                    reviewState = "MISSING_ENDPOINT";
                    conflictType = "ENDPOINT_MISSING";
                    if (!srcExists) {
                        errors.add("缺少起点实体：" + srcKey);
                    }
                    if (!tgtExists) {
                        errors.add("缺少终点实体：" + tgtKey);
                    }
                } else if (existsInGraph && !reviewed) {
                    reviewState = "CONFLICT";
                    conflictType = "EXISTS_IN_GRAPH";
                    errors.add("Neo4j 图库中已存在相同关系边：" + edgeKey);
                    rec.setImportAction("UPDATE");
                } else if ("DERIVED".equalsIgnoreCase(rec.getGenerationMode()) && !reviewed) {
                    reviewState = "DERIVED";
                } else {
                    reviewState = "READY";
                    if (rec.getImportAction() == null || rec.getImportAction().isBlank()) {
                        rec.setImportAction(existsInGraph ? "UPDATE" : "INSERT");
                    }
                }

                if (!relSchemaMap.isEmpty() && rec.getLabel() != null
                        && !relSchemaMap.containsKey(rec.getLabel().toUpperCase())
                        && "READY".equals(reviewState)) {
                    warningCount++;
                }

                rec.setQualityFingerprint(JsonUtils.sha256(
                        "R|" + edgeKey + "|" + conflictType + "|" + JsonUtils.toJson(props)
                ));
            }

            rec.setReviewState(reviewState);
            rec.setConflictType(conflictType);
            rec.setValidationErrorsJson(JsonUtils.toJson(errors));
            rec.setUpdatedAt(OffsetDateTime.now());

            stateCounts.merge(reviewState, 1, Integer::sum);
            if ("ERROR".equals(reviewState) || "MISSING_ENDPOINT".equals(reviewState) || "CONFLICT".equals(reviewState)) {
                blockingCount++;
            } else if ("DERIVED".equals(reviewState)) {
                warningCount++;
            }
        }

        return new ValidationSummary(blockingCount == 0, blockingCount, warningCount, stateCounts);
    }

    public Map<String, Object> validateSchema(KgSchemaDto schema) {
        List<Map<String, Object>> errors = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        if (schema == null || schema.getEntityTypes() == null || schema.getEntityTypes().isEmpty()) {
            errors.add(issue("EMPTY_SCHEMA", "ERROR", "schema", "Schema 至少需要定义 1 个实体类型"));
            return Map.of("valid", false, "errors", errors, "warnings", warnings);
        }

        Set<String> labels = new HashSet<>();
        for (KgSchemaDto.EntityTypeDef et : schema.getEntityTypes()) {
            if (et.getLabel() == null || et.getLabel().isBlank()) {
                errors.add(issue("INVALID_LABEL", "ERROR", "entityTypes", "存在未命名的实体类型标签"));
                continue;
            }
            if (!et.getLabel().matches("[A-Za-z][A-Za-z0-9_]*")) {
                errors.add(issue("INVALID_LABEL_FORMAT", "ERROR", et.getLabel(), "实体标签需为英文字母开头的标识符：" + et.getLabel()));
            }
            if (!labels.add(et.getLabel())) {
                errors.add(issue("DUPLICATE_LABEL", "ERROR", et.getLabel(), "存在重复的实体类型标签：" + et.getLabel()));
            }
            if (et.getPrimaryKey() == null || et.getPrimaryKey().isBlank()) {
                errors.add(issue("MISSING_PRIMARY_KEY", "ERROR", et.getLabel(), "实体类型 " + et.getLabel() + " 缺少主键字段定义"));
            }
            if ((et.isInferredByCommonsense() || !et.isGrounded()) && !et.isUserConfirmed()) {
                warnings.add(issue("NO_SOURCE_EVIDENCE", "WARNING", "ENTITY", et.getLabel(),
                        "实体类型 " + et.getLabel() + "（" + et.getDisplayName() + "）由模型领域常识补全、缺少直接原文依据，建议审阅确认"));
            }
        }

        if (schema.getRelationTypes() != null) {
            Set<String> relKeys = new HashSet<>();
            for (KgSchemaDto.RelationTypeDef rt : schema.getRelationTypes()) {
                if (rt.getType() == null || rt.getType().isBlank()) {
                    errors.add(issue("INVALID_REL_TYPE", "ERROR", "relationTypes", "存在未命名的关系类型"));
                    continue;
                }
                if (rt.getSourceLabel() != null && !rt.getSourceLabel().isBlank() && !labels.contains(rt.getSourceLabel())) {
                    errors.add(issue("UNKNOWN_SOURCE_LABEL", "ERROR", "RELATION", rt.getType(),
                            "关系 " + rt.getType() + " 的起点实体类型未定义：" + rt.getSourceLabel()));
                }
                if (rt.getTargetLabel() != null && !rt.getTargetLabel().isBlank() && !labels.contains(rt.getTargetLabel())) {
                    errors.add(issue("UNKNOWN_TARGET_LABEL", "ERROR", "RELATION", rt.getType(),
                            "关系 " + rt.getType() + " 的终点实体类型未定义：" + rt.getTargetLabel()));
                }
                String rk = rt.getSourceLabel() + "|" + rt.getType() + "|" + rt.getTargetLabel();
                if (!relKeys.add(rk)) {
                    warnings.add(issue("DUPLICATE_RELATION_DEF", "WARNING", "RELATION", rt.getType(), "存在重复关系定义：" + rk));
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", errors.isEmpty());
        result.put("errors", errors);
        result.put("warnings", warnings);
        return result;
    }

    public static Map<String, Integer> initStateCounts() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("READY", 0);
        map.put("DERIVED", 0);
        map.put("CONFLICT", 0);
        map.put("ERROR", 0);
        map.put("MISSING_ENDPOINT", 0);
        map.put("SKIPPED", 0);
        return map;
    }

    private String buildMultiValueConflictMessage(Map<String, Object> props) {
        Object c = props.get("_conflicts");
        if (c instanceof Map<?, ?> cm && !cm.isEmpty()) {
            StringBuilder sb = new StringBuilder("检测到跨文档多口径数值冲突：");
            cm.forEach((k, v) -> sb.append(k).append(" -> ").append(v).append("；"));
            return sb.toString();
        }
        return "检测到跨文档多口径属性冲突，请点击原文复核并裁决最终值";
    }

    private Map<String, Object> issue(String code, String severity, String target, String message) {
        return issue(code, severity, "ENTITY", target, message);
    }

    private Map<String, Object> issue(String code, String severity, String targetType, String target, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("severity", severity);
        m.put("targetType", targetType);
        m.put("targetKey", target);
        m.put("target", target);
        if ("RELATION".equals(targetType)) {
            m.put("relationType", target);
        } else {
            m.put("label", target);
        }
        m.put("message", message);
        return m;
    }

    public record ValidationSummary(
            boolean valid,
            int blockingCount,
            int warningCount,
            Map<String, Integer> summaryByState
    ) {}
}
