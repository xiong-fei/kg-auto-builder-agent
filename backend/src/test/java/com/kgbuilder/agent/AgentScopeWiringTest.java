package com.kgbuilder.agent;

import com.kgbuilder.config.KgProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.hook.Hook;
import io.agentscope.core.message.Msg;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AgentScopeWiringTest {

    @Test
    void verifiesAgentScope2xToolkitHookAndModelBuilders() {
        KgProperties props = new KgProperties();
        props.getLlm().setMode("auto");
        AgentScopeProbeConfig.AgentScopeRuntimeFactory factory =
                new AgentScopeProbeConfig.AgentScopeRuntimeFactory(props);

        // No API key -> safe fallback without network call
        assertThat(factory.resolveActiveProvider()).isEqualTo("mock-fallback");
        assertThat(factory.createChatModel()).isEmpty();
        assertThat(factory.getProbeToolNames()).contains("kg_runtime_ping");

        // Verify OpenAI-compatible builder + ReActAgent builder wiring offline
        props.getLlm().setMode("openai");
        props.getLlm().getOpenai().setApiKey("sk-test-offline-only");
        Optional<Model> model = factory.createChatModel();
        assertThat(model).isPresent();
        assertThat(model.get().getModelName()).isEqualTo("deepseek-chat");

        List<Map<String, Object>> traces = new ArrayList<>();
        Hook traceHook = factory.createTraceHook(traces::add);
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new AgentScopeProbeConfig.RuntimeProbeTools());

        Optional<ReActAgent> agent = factory.buildReActAgent(
                "ProbeAgent",
                "You are a verification probe agent.",
                toolkit,
                traceHook,
                3
        );
        assertThat(agent).isPresent();
        assertThat(agent.get().getName()).isEqualTo("ProbeAgent");

        Msg msg = factory.createUserMsg("hello");
        assertThat(msg.getTextContent()).isEqualTo("hello");
    }
}
