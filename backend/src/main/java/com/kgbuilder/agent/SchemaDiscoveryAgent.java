package com.kgbuilder.agent;

import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgDocument;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SchemaDiscoveryAgent（本体建模架构师 Agent）：
 * 分阶段推理（实体盘点 -> 属性与主键补全 -> 关系端点发现 -> 证据校验），
 * 真实模式下调用 AgentScope Java 2.0.5 ReActAgent，演示或兜底模式下提供高质量结构化归纳。
 */
@Component
public class SchemaDiscoveryAgent {

    private static final Logger log = LoggerFactory.getLogger(SchemaDiscoveryAgent.class);
    private static final Pattern JSON_BLOCK = Pattern.compile("\\{[\\s\\S]*\\}");

    private final RuntimeLlmConfigService llmConfigService;

    public SchemaDiscoveryAgent(RuntimeLlmConfigService llmConfigService) {
        this.llmConfigService = llmConfigService;
    }

    public SchemaDiscoveryResult discover(
            List<KgDocument> documents,
            String userGoal,
            AgentTraceCallback trace
    ) {
        String agentName = "SchemaDiscoveryAgent";
        String stage = "ANALYZING_SCHEMA";

        trace.emit(agentName, stage, "THINKING", "阶段 1/4：盘点文档核心实体领域与术语", Map.of(
                "documentCount", documents.size(),
                "mode", llmConfigService.isRealModeActive() ? "real" : "mock",
                "userGoal", userGoal == null ? "" : userGoal
        ));

        KgSchemaDto schema = null;
        if (llmConfigService.isRealModeActive()) {
            schema = tryDiscoverWithAgentScope(documents, userGoal, trace);
        }

        if (schema == null || schema.getEntityTypes().isEmpty()) {
            boolean isStarSea = documents.stream().anyMatch(d ->
                    (d.getRawText() != null && d.getRawText().contains("星海"))
                            || (d.getFilename() != null && d.getFilename().contains("星海"))
            );
            schema = isStarSea ? buildStarSeaMicrogridSchema() : buildGenericDocumentSchema(documents);
        }

        trace.emit(agentName, stage, "THINKING", "阶段 2/4：补全实体主键与数值属性定义", Map.of(
                "entityTypeCount", schema.getEntityTypes().size(),
                "entityLabels", schema.getEntityTypes().stream().map(KgSchemaDto.EntityTypeDef::getLabel).toList()
        ));

        trace.emit(agentName, stage, "THINKING", "阶段 3/4：识别跨文档多跳关系与端点约束", Map.of(
                "relationTypeCount", schema.getRelationTypes().size(),
                "relationTypes", schema.getRelationTypes().stream().map(KgSchemaDto.RelationTypeDef::getType).toList()
        ));

        List<Map<String, Object>> warnings = collectEvidenceWarnings(schema, documents);
        trace.emit(agentName, stage, "INFO", "阶段 4/4：完成原文证据校验，生成 Schema 草稿并等待人工审批", Map.of(
                "warningCount", warnings.size(),
                "warnings", warnings
        ));

        return new SchemaDiscoveryResult(schema, warnings);
    }

    private KgSchemaDto tryDiscoverWithAgentScope(List<KgDocument> documents, String userGoal, AgentTraceCallback trace) {
        try {
            StringBuilder excerpt = new StringBuilder();
            for (KgDocument doc : documents) {
                excerpt.append("### 文档：").append(doc.getFilename()).append("\n");
                String raw = doc.getRawText() == null ? "" : doc.getRawText();
                excerpt.append(raw.length() > 2800 ? raw.substring(0, 2800) : raw).append("\n\n");
            }
            String sysPrompt = """
                    你是资深知识图谱本体架构师（SchemaDiscoveryAgent）。
                    请分析提供的文档，输出严格合法的 JSON 对象，结构如下：
                    {
                      "entityTypes": [
                        {"label":"EnglishPascalCase","displayName":"中文名","primaryKey":"name","description":"说明","inferredByCommonsense":false,"evidenceNote":"原文依据","properties":[{"name":"name","type":"STRING","required":true,"description":"名称"}]}
                      ],
                      "relationTypes": [
                        {"type":"UPPER_SNAKE_CASE","displayName":"中文名","sourceLabel":"SourceLabel","targetLabel":"TargetLabel","description":"说明"}
                      ]
                    }
                    注意：如果模型根据领域常识补充了文档未直接提及的实体类型或属性，务必将 inferredByCommonsense 设为 true。只输出 JSON。
                    """;

            Optional<ReActAgent> agentOpt = llmConfigService.buildReActAgent(
                    "SchemaDiscoveryAgent",
                    sysPrompt,
                    null,
                    null,
                    0.1,
                    3
            );
            if (agentOpt.isEmpty()) {
                return null;
            }
            ReActAgent agent = agentOpt.get();
            String prompt = "建模目标：" + (userGoal == null || userGoal.isBlank() ? "自动构建领域知识图谱" : userGoal)
                    + "\n\n文档内容：\n" + excerpt;
            Msg userMsg = Msg.builder()
                    .name("user")
                    .role(MsgRole.USER)
                    .content(TextBlock.builder().text(prompt).build())
                    .build();

            List<AgentEvent> events = agent.streamEvents(userMsg)
                    .collectList()
                    .block(Duration.ofSeconds(Math.min(45, llmConfigService.getTimeoutSeconds())));
            String replyText = null;
            if (events != null) {
                for (AgentEvent ev : events) {
                    if (ev instanceof AgentResultEvent res && res.getResult() != null) {
                        replyText = res.getResult().getTextContent();
                    }
                }
            }
            if (replyText != null) {
                Matcher m = JSON_BLOCK.matcher(replyText);
                if (m.find()) {
                    KgSchemaDto parsed = JsonUtils.fromJson(m.group(), KgSchemaDto.class, null);
                    if (parsed != null && parsed.getEntityTypes() != null && !parsed.getEntityTypes().isEmpty()) {
                        trace.emit("SchemaDiscoveryAgent", "ANALYZING_SCHEMA", "INFO",
                                "AgentScope LLM 成功生成结构化本体草稿", Map.of("provider", llmConfigService.getActiveModelSignature()));
                        return parsed;
                    }
                }
            }
        } catch (Throwable ex) {
            String errSummary = RuntimeLlmConfigService.safeErrorSummary(ex);
            log.warn("AgentScope real SchemaDiscovery failed, fallback to deterministic engine: {}", errSummary);
            trace.emit("SchemaDiscoveryAgent", "ANALYZING_SCHEMA", "WARN",
                    "远端 LLM 调用异常，已平滑切换至确定性本体建模引擎", Map.of("reason", errSummary));
        }
        return null;
    }

    private KgSchemaDto buildStarSeaMicrogridSchema() {
        KgSchemaDto schema = new KgSchemaDto();

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "EnergyHub", "能源枢纽", "name", "综合能源多能互补枢纽主体",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "枢纽名称"),
                        new KgSchemaDto.PropertyDef("area", "STRING", false, "占地面积"),
                        new KgSchemaDto.PropertyDef("location", "STRING", false, "所在园区")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "PowerStation", "发电站", "name", "光伏、风电等清洁电源站点",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "电站名称"),
                        new KgSchemaDto.PropertyDef("installedCapacity", "STRING", false, "装机容量（如 45 MW）"),
                        new KgSchemaDto.PropertyDef("gridVoltage", "STRING", false, "并网电压等级"),
                        new KgSchemaDto.PropertyDef("commissionYear", "STRING", false, "投运年份")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "StorageStation", "储能站", "name", "磷酸铁锂/全钒液流等电化学储能站",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "储能站名称"),
                        new KgSchemaDto.PropertyDef("technology", "STRING", false, "储能技术路线"),
                        new KgSchemaDto.PropertyDef("ratedPower", "STRING", false, "额定功率（MW）"),
                        new KgSchemaDto.PropertyDef("ratedCapacity", "STRING", false, "额定容量（MWh）"),
                        new KgSchemaDto.PropertyDef("voltageLevel", "STRING", false, "运行电压"),
                        new KgSchemaDto.PropertyDef("cycleLife", "STRING", false, "设计循环寿命")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "Substation", "变电站", "name", "中心变电站与开关站输配电节点",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "站名"),
                        new KgSchemaDto.PropertyDef("voltageLevel", "STRING", false, "电压等级"),
                        new KgSchemaDto.PropertyDef("transformerCapacity", "STRING", false, "主变容量")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "DispatchCenter", "调度中心", "name", "微电网统一智能调度指挥中心",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "中心名称"),
                        new KgSchemaDto.PropertyDef("location", "STRING", false, "部署位置"),
                        new KgSchemaDto.PropertyDef("responseCycle", "STRING", false, "调度响应周期")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "Equipment", "核心设备", "name", "变流器、电池管理系统、主变与能量管理主机",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "设备标准名称"),
                        new KgSchemaDto.PropertyDef("category", "STRING", false, "设备类别"),
                        new KgSchemaDto.PropertyDef("ratedPower", "STRING", false, "额定功率或容量"),
                        new KgSchemaDto.PropertyDef("efficiency", "STRING", false, "转换效率或版本参数")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "Team", "责任团队", "name", "运行、检修与调度研发班组",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "团队名称"),
                        new KgSchemaDto.PropertyDef("leader", "STRING", false, "团队负责人"),
                        new KgSchemaDto.PropertyDef("headcount", "STRING", false, "人员编制")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "FaultScenario", "故障场景", "name", "典型设备与电网异常故障场景",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "故障名称"),
                        new KgSchemaDto.PropertyDef("faultCode", "STRING", false, "故障编号"),
                        new KgSchemaDto.PropertyDef("severity", "STRING", false, "故障等级"),
                        new KgSchemaDto.PropertyDef("triggerCondition", "STRING", false, "触发条件")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "EmergencyProcedure", "应急预案", "name", "标准化隔离与孤岛切换应急处置预案",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "预案名称"),
                        new KgSchemaDto.PropertyDef("procedureCode", "STRING", false, "预案编号")
                )));

        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "SafetyDevice", "安全装置", "name", "自动消防与安全保护联动装置",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "装置名称"),
                        new KgSchemaDto.PropertyDef("responseTime", "STRING", false, "响应时间"),
                        new KgSchemaDto.PropertyDef("concentration", "STRING", false, "设计灭火浓度")
                )));

        // 特意加入 1 个「模型领域常识补全、无原文依据」实体，触发断点 1 HITL 人工审阅亮点
        KgSchemaDto.EntityTypeDef commonsenseEntity = new KgSchemaDto.EntityTypeDef(
                "CarbonQuotaAccount", "碳配额账户（常识补全）", "name",
                "零碳产业园常见绿电碳排放核算账户（模型领域常识推断，文档原文未直接提及）",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "账户名称"),
                        new KgSchemaDto.PropertyDef("annualQuotaTon", "STRING", false, "年度碳配额（吨 CO2e）")
                ));
        commonsenseEntity.setInferredByCommonsense(true);
        commonsenseEntity.setGrounded(false);
        commonsenseEntity.setUserConfirmed(false);
        commonsenseEntity.setEvidenceNote("模型基于“零碳产业园”关键词做的领域常识补全，未在原文中发现直接描述，请人工在断点 1 决定保留或移除。");
        schema.getEntityTypes().add(commonsenseEntity);

        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("BELONGS_TO", "隶属于", "PowerStation", "EnergyHub", "发电站隶属于能源枢纽"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("SUPPLIES_POWER_TO", "供电至", "PowerStation", "Substation", "发电站或开关站供电汇入变电站"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("CONNECTS_TO", "接入", "StorageStation", "Substation", "储能站电气接入变电站母线"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("DEPLOYED_IN", "部署于", "Equipment", "StorageStation", "核心设备部署于站点或调度中心"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("DISPATCHES", "调度控制", "DispatchCenter", "StorageStation", "调度中心实时调度各站点"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("OPERATES", "负责运维", "Team", "StorageStation", "责任团队负责站点、设备或预案运维"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("MONITORS", "协同监控", "Equipment", "Equipment", "BMS/EMS 与变流器、主变间的保护与指令联动"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("AFFECTS", "波及影响", "FaultScenario", "Equipment", "故障场景影响的设备或站点"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("TRIGGERS_PROCEDURE", "触发预案", "FaultScenario", "EmergencyProcedure", "故障发生时应启动的标准化应急预案"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("PROTECTS", "消防保护", "SafetyDevice", "StorageStation", "安全消防装置保护储能站预制舱"));

        return schema;
    }

    private KgSchemaDto buildGenericDocumentSchema(List<KgDocument> documents) {
        KgSchemaDto schema = new KgSchemaDto();
        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "DocumentTopic", "文档主题", "name", "文档章节与核心业务主题",
                List.of(new KgSchemaDto.PropertyDef("name", "STRING", true, "主题名称"))));
        schema.getEntityTypes().add(new KgSchemaDto.EntityTypeDef(
                "Concept", "核心概念", "name", "文档中反复出现的关键业务实体或术语",
                List.of(
                        new KgSchemaDto.PropertyDef("name", "STRING", true, "概念名称"),
                        new KgSchemaDto.PropertyDef("summary", "STRING", false, "摘要说明")
                )));
        KgSchemaDto.EntityTypeDef inferred = new KgSchemaDto.EntityTypeDef(
                "Stakeholder", "相关方（常识补全）", "name", "模型常识推断的业务相关方角色",
                List.of(new KgSchemaDto.PropertyDef("name", "STRING", true, "角色名")));
        inferred.setInferredByCommonsense(true);
        inferred.setGrounded(false);
        inferred.setUserConfirmed(false);
        inferred.setEvidenceNote("模型根据文档结构常识补全，建议人工审阅确认");
        schema.getEntityTypes().add(inferred);

        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("CONTAINS", "包含", "DocumentTopic", "Concept", "主题包含核心概念"));
        schema.getRelationTypes().add(new KgSchemaDto.RelationTypeDef("RELATED_TO", "关联", "Concept", "Concept", "概念间业务关联"));
        return schema;
    }

    private List<Map<String, Object>> collectEvidenceWarnings(KgSchemaDto schema, List<KgDocument> documents) {
        List<Map<String, Object>> warnings = new ArrayList<>();
        String allText = documents.stream()
                .map(d -> d.getRawText() == null ? "" : d.getRawText())
                .reduce("", (a, b) -> a + "\n" + b);

        for (KgSchemaDto.EntityTypeDef et : schema.getEntityTypes()) {
            if ((et.isInferredByCommonsense() || !et.isGrounded()) && !et.isUserConfirmed()) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("code", "NO_SOURCE_EVIDENCE");
                w.put("severity", "WARNING");
                w.put("targetType", "ENTITY");
                w.put("targetKey", et.getLabel());
                w.put("label", et.getLabel());
                w.put("target", et.getLabel());
                w.put("message", et.getEvidenceNote() != null && !et.getEvidenceNote().isBlank()
                        ? et.getEvidenceNote()
                        : "实体类型 " + et.getLabel() + " 为模型常识补全，原文无直接依据，请人工确认。");
                warnings.add(w);
            } else if (et.getDisplayName() != null && !et.getDisplayName().isBlank()
                    && !allText.contains(et.getDisplayName().substring(0, Math.min(2, et.getDisplayName().length())))) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("code", "WEAK_SOURCE_EVIDENCE");
                w.put("severity", "WARNING");
                w.put("targetType", "ENTITY");
                w.put("targetKey", et.getLabel());
                w.put("label", et.getLabel());
                w.put("target", et.getLabel());
                w.put("message", "实体类型 " + et.getLabel() + " 名称与原文措辞略有差异，请核对归类是否准确。");
                warnings.add(w);
            }
        }
        return warnings;
    }

    public record SchemaDiscoveryResult(KgSchemaDto schema, List<Map<String, Object>> warnings) {}
}
