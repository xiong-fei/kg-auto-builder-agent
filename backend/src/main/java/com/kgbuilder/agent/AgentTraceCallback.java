package com.kgbuilder.agent;

import java.util.Map;

@FunctionalInterface
public interface AgentTraceCallback {
    void emit(String agentName, String stage, String eventType, String title, Map<String, Object> detail);
}
