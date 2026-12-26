package com.kgbuilder.agent;

import com.kgbuilder.config.KgProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.embedding.dashscope.DashScopeTextEmbedding;
import io.agentscope.core.embedding.openai.OpenAITextEmbedding;
import io.agentscope.core.hook.Hook;
import io.agentscope.core.hook.HookEvent;
import io.agentscope.core.hook.PostActingEvent;
import io.agentscope.core.hook.PostReasoningEvent;
import io.agentscope.core.hook.PreActingEvent;
import io.agentscope.core.hook.PreReasoningEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/**
 * AgentScope Java 2.x 运行时工厂与探针配置。
 * 统一封装 DashScope / OpenAI 兼容模型路由、Embedding 模型创建、Toolkit 注册与 Hook 轨迹捕获。
 */
@Configuration
public class AgentScopeProbeConfig {

    @Bean
    public AgentScopeRuntimeFactory agentScopeRuntimeFactory(KgProperties properties) {
        return new AgentScopeRuntimeFactory(properties);
    }

    public static class AgentScopeRuntimeFactory {

        private final KgProperties properties;
        private final Toolkit probeToolkit;

        public AgentScopeRuntimeFactory(KgProperties properties) {
            this.properties = properties;
            this.probeToolkit = new Toolkit();
            this.probeToolkit.registerTool(new RuntimeProbeTools());
        }

        public String resolveActiveProvider() {
            String mode = Optional.ofNullable(properties.getLlm().getMode()).orElse("auto").trim().toLowerCase();
            if ("mock".equals(mode)) {
                return "mock";
            }
            boolean hasDashScope = isConfiguredKey(properties.getLlm().getDashscope().getApiKey());
            boolean hasOpenAi = isConfiguredKey(properties.getLlm().getOpenai().getApiKey());

            if ("dashscope".equals(mode)) {
                return hasDashScope ? "dashscope" : "mock-fallback";
            }
            if ("openai".equals(mode)) {
                return hasOpenAi ? "openai" : "mock-fallback";
            }
            // auto mode
            if (hasDashScope) {
                return "dashscope";
            }
            if (hasOpenAi) {
                return "openai";
            }
            return "mock-fallback";
        }

        public Optional<Model> createChatModel() {
            String provider = resolveActiveProvider();
            if ("dashscope".equals(provider)) {
                KgProperties.DashScope ds = properties.getLlm().getDashscope();
                GenerateOptions options = GenerateOptions.builder()
                        .temperature(0.1)
                        .build();
                return Optional.of(
                        DashScopeChatModel.builder()
                                .apiKey(ds.getApiKey())
                                .baseUrl(ds.getBaseUrl())
                                .modelName(ds.getModel())
                                .stream(false)
                                .defaultOptions(options)
                                .build()
                );
            }
            if ("openai".equals(provider)) {
                KgProperties.OpenAi oa = properties.getLlm().getOpenai();
                GenerateOptions options = GenerateOptions.builder()
                        .temperature(0.1)
                        .build();
                return Optional.of(
                        OpenAIChatModel.builder()
                                .apiKey(oa.getApiKey())
                                .baseUrl(oa.getBaseUrl())
                                .modelName(oa.getModel())
                                .stream(false)
                                .generateOptions(options)
                                .build()
                );
            }
            return Optional.empty();
        }

        public Optional<EmbeddingModel> createEmbeddingModel() {
            String provider = resolveActiveProvider();
            int dims = properties.getLlm().getEmbeddingDimensions();
            if ("dashscope".equals(provider)) {
                KgProperties.DashScope ds = properties.getLlm().getDashscope();
                return Optional.of(
                        DashScopeTextEmbedding.builder()
                                .apiKey(ds.getApiKey())
                                .baseUrl(ds.getBaseUrl())
                                .modelName(ds.getEmbeddingModel())
                                .dimensions(dims)
                                .build()
                );
            }
            if ("openai".equals(provider)) {
                KgProperties.OpenAi oa = properties.getLlm().getOpenai();
                String embKey = isConfiguredKey(oa.getEmbeddingApiKey()) ? oa.getEmbeddingApiKey() : oa.getApiKey();
                if (!isConfiguredKey(embKey)) {
                    return Optional.empty();
                }
                return Optional.of(
                        OpenAITextEmbedding.builder()
                                .apiKey(embKey)
                                .baseUrl(oa.getEmbeddingBaseUrl())
                                .modelName(oa.getEmbeddingModel())
                                .dimensions(dims)
                                .build()
                );
            }
            return Optional.empty();
        }

        public Optional<ReActAgent> buildReActAgent(
                String name,
                String sysPrompt,
                Toolkit toolkit,
                Hook traceHook,
                int maxIters
        ) {
            return createChatModel().map(model -> {
                ReActAgent.Builder builder = ReActAgent.builder()
                        .name(name)
                        .sysPrompt(sysPrompt)
                        .model(model)
                        .maxIters(maxIters);
                if (toolkit != null) {
                    builder.toolkit(toolkit);
                }
                if (traceHook != null) {
                    builder.hook(traceHook);
                }
                return builder.build();
            });
        }

        public Hook createTraceHook(Consumer<Map<String, Object>> eventSink) {
            return new Hook() {
                @Override
                public <T extends HookEvent> Mono<T> onEvent(T event) {
                    if (eventSink != null) {
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("eventType", event.getType().name());
                        payload.put("agentName", event.getAgent() != null ? event.getAgent().getName() : "unknown");
                        payload.put("timestamp", event.getTimestamp());
                        if (event instanceof PreReasoningEvent pre) {
                            payload.put("inputCount", pre.getInputMessages() != null ? pre.getInputMessages().size() : 0);
                        } else if (event instanceof PostReasoningEvent post && post.getReasoningMessage() != null) {
                            payload.put("text", post.getReasoningMessage().getTextContent());
                        } else if (event instanceof PreActingEvent preAct && preAct.getToolUse() != null) {
                            payload.put("toolName", preAct.getToolUse().getName());
                            payload.put("toolInput", preAct.getToolUse().getInput());
                        } else if (event instanceof PostActingEvent postAct && postAct.getToolUse() != null) {
                            payload.put("toolName", postAct.getToolUse().getName());
                        }
                        eventSink.accept(payload);
                    }
                    return Mono.just(event);
                }
            };
        }

        public Msg createUserMsg(String text) {
            return Msg.builder()
                    .name("user")
                    .role(MsgRole.USER)
                    .content(TextBlock.builder().text(text).build())
                    .build();
        }

        public Set<String> getProbeToolNames() {
            return probeToolkit.getToolNames();
        }

        public Map<String, Object> probeSummary() {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("framework", "AgentScope Java");
            info.put("configuredMode", properties.getLlm().getMode());
            info.put("activeProvider", resolveActiveProvider());
            info.put("embeddingDimensions", properties.getLlm().getEmbeddingDimensions());
            info.put("registeredProbeTools", probeToolkit.getToolNames());
            info.put("verifiedClasses", List.of(
                    ReActAgent.class.getName(),
                    OpenAIChatModel.class.getName(),
                    DashScopeChatModel.class.getName(),
                    DashScopeTextEmbedding.class.getName(),
                    OpenAITextEmbedding.class.getName(),
                    Toolkit.class.getName(),
                    Hook.class.getName(),
                    Msg.class.getName()
            ));
            return info;
        }

        private boolean isConfiguredKey(String key) {
            if (!StringUtils.hasText(key)) {
                return false;
            }
            String trimmed = key.trim();
            return !trimmed.startsWith("你的") && !"YOUR_API_KEY".equalsIgnoreCase(trimmed);
        }
    }

    public static class RuntimeProbeTools {

        @Tool(name = "kg_runtime_ping", description = "探活工具：验证 AgentScope Toolkit 与注解反射机制正常工作")
        public String ping(
                @ToolParam(name = "echo", required = true, description = "回显内容") String echo
        ) {
            return "pong:" + echo;
        }
    }
}
