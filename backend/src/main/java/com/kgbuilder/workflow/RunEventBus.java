package com.kgbuilder.workflow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.entity.KgAgentTrace;
import com.kgbuilder.model.mapper.KgAgentTraceMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 工作流轨迹持久化与 SSE 实时广播总线（支持按 lastTraceId 断线重连回放）。
 */
@Component
public class RunEventBus {

    private static final Logger log = LoggerFactory.getLogger(RunEventBus.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final KgAgentTraceMapper traceMapper;
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public RunEventBus(KgAgentTraceMapper traceMapper) {
        this.traceMapper = traceMapper;
    }

    public SseEmitter subscribe(String runId, Long lastTraceId) {
        SseEmitter emitter = new SseEmitter(300_000L);
        CopyOnWriteArrayList<SseEmitter> list = emitters.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        Runnable cleanup = () -> {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(runId, list);
            }
        };
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // 回放断线期间或连接前的历史 trace
        long afterId = lastTraceId != null ? lastTraceId : 0L;
        List<KgAgentTrace> history = traceMapper.selectList(
                new LambdaQueryWrapper<KgAgentTrace>()
                        .eq(KgAgentTrace::getRunId, runId)
                        .gt(KgAgentTrace::getId, afterId)
                        .orderByAsc(KgAgentTrace::getId)
        );
        for (KgAgentTrace t : history) {
            sendQuietly(emitter, "AGENT_TRACE", toTraceVo(t), String.valueOf(t.getId()));
        }
        return emitter;
    }

    public Map<String, Object> recordTrace(
            String runId,
            String agentName,
            String stage,
            String eventType,
            String title,
            Map<String, Object> detail
    ) {
        KgAgentTrace entity = new KgAgentTrace();
        entity.setRunId(runId);
        entity.setAgentName(agentName);
        entity.setStage(stage);
        entity.setEventType(eventType);
        entity.setTitle(title);
        entity.setDetailJson(JsonUtils.toJson(detail == null ? Map.of() : detail));
        entity.setCreatedAt(OffsetDateTime.now());
        traceMapper.insert(entity);

        Map<String, Object> vo = toTraceVo(entity);
        broadcast(runId, "AGENT_TRACE", vo, String.valueOf(entity.getId()));
        return vo;
    }

    public void publishEvent(String runId, String eventName, Map<String, Object> payload) {
        broadcast(runId, eventName, payload, null);
    }

    public List<Map<String, Object>> listTraces(String runId) {
        return traceMapper.selectList(
                new LambdaQueryWrapper<KgAgentTrace>()
                        .eq(KgAgentTrace::getRunId, runId)
                        .orderByAsc(KgAgentTrace::getId)
        ).stream().map(this::toTraceVo).toList();
    }

    private void broadcast(String runId, String eventName, Map<String, Object> payload, String id) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.get(runId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            if (!sendQuietly(emitter, eventName, payload, id)) {
                list.remove(emitter);
            }
        }
    }

    private boolean sendQuietly(SseEmitter emitter, String eventName, Map<String, Object> payload, String id) {
        try {
            SseEmitter.SseEventBuilder builder = SseEmitter.event()
                    .name(eventName)
                    .data(payload);
            if (id != null) {
                builder.id(id);
            }
            emitter.send(builder);
            return true;
        } catch (Exception ex) {
            log.debug("SSE emitter closed for event {}: {}", eventName, ex.getMessage());
            return false;
        }
    }

    private Map<String, Object> toTraceVo(KgAgentTrace t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", t.getId());
        m.put("runId", t.getRunId());
        m.put("agentName", t.getAgentName());
        m.put("stage", t.getStage());
        m.put("eventType", t.getEventType());
        m.put("title", t.getTitle());
        m.put("detail", JsonUtils.fromJson(t.getDetailJson(), MAP_TYPE, Map.of()));
        m.put("createdAt", t.getCreatedAt());
        return m;
    }
}
