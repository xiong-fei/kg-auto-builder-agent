package com.kgbuilder.agent;

import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgExtractionRecord;
import com.kgbuilder.quality.QualityValidationService;
import com.kgbuilder.store.graph.GraphStore;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * QualityCriticAgent（质量审计子 Agent）：
 * 联合确定性规则引擎与图数据库现存记录检查，输出 6 态复核分布与冲突指纹。
 */
@Component
public class QualityCriticAgent {

    private final QualityValidationService validationService;

    public QualityCriticAgent(QualityValidationService validationService) {
        this.validationService = validationService;
    }

    public QualityValidationService.ValidationSummary audit(
            Long projectId,
            KgSchemaDto schema,
            List<KgExtractionRecord> candidates,
            GraphStore graphStore,
            AgentTraceCallback trace
    ) {
        String agentName = "QualityCriticAgent";
        String stage = "EXTRACTING_DATA";

        trace.emit(agentName, stage, "THINKING", "比对 Neo4j 现存图谱记录并执行跨文档口径冲突审计", Map.of(
                "candidateCount", candidates.size(),
                "storeType", graphStore.storeType()
        ));

        GraphStore.ExistingGraphSnapshot existing = graphStore.inspectExistingRecords(projectId, candidates);
        QualityValidationService.ValidationSummary summary = validationService.evaluateAll(schema, candidates, existing);

        trace.emit(agentName, stage, "INFO", "质量核查完成：已标注 6 态复核结果，等待人工质量复核与裁决", Map.of(
                "valid", summary.valid(),
                "blockingCount", summary.blockingCount(),
                "warningCount", summary.warningCount(),
                "summaryByState", summary.summaryByState()
        ));

        return summary;
    }
}
