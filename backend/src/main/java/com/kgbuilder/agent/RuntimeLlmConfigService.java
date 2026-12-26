package com.kgbuilder.agent;

import com.kgbuilder.config.KgProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.embedding.dashscope.DashScopeTextEmbedding;
import io.agentscope.core.embedding.openai.OpenAITextEmbedding;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.dashscope.DashScopeChatModel;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * 运行态 LLM & AgentScope 2.0.5 模型配置管理器。
 * 支持热切 mode (auto/real/mock)、provider (dashscope/openai)、apiKey/baseUrl/model，
 * 全部配置仅存内存，绝不回传明文 Key 或落盘写入。
 */
@Service
public class RuntimeLlmConfigService {

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final int embeddingDimensions;
    private final int timeoutSeconds;

    private String configuredMode;
    private String provider;
    private String apiKey;
    private String baseUrl;
    private String model;
    private String embeddingModel;
    private String embeddingBaseUrl;

    public RuntimeLlmConfigService(KgProperties properties) {
        KgProperties.Llm llm = properties.getLlm();
        this.embeddingDimensions = llm.getEmbeddingDimensions() > 0 ? llm.getEmbeddingDimensions() : 1024;
        this.timeoutSeconds = llm.getTimeoutSeconds() > 0 ? llm.getTimeoutSeconds() : 120;

        String rawMode = normalizeMode(llm.getMode());
        boolean hasDs = isValidKey(llm.getDashscope().getApiKey());
        boolean hasOa = isValidKey(llm.getOpenai().getApiKey());

        if ("dashscope".equalsIgnoreCase(llm.getMode()) || ("auto".equals(rawMode) && hasDs)) {
            this.configuredMode = "dashscope".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "dashscope";
            this.apiKey = safeTrim(llm.getDashscope().getApiKey());
            this.baseUrl = llm.getDashscope().getBaseUrl();
            this.model = llm.getDashscope().getModel();
            this.embeddingModel = llm.getDashscope().getEmbeddingModel();
            this.embeddingBaseUrl = llm.getDashscope().getBaseUrl();
        } else if ("openai".equalsIgnoreCase(llm.getMode()) || ("auto".equals(rawMode) && hasOa)) {
            this.configuredMode = "openai".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "openai";
            this.apiKey = safeTrim(llm.getOpenai().getApiKey());
            this.baseUrl = llm.getOpenai().getBaseUrl();
            this.model = llm.getOpenai().getModel();
            this.embeddingModel = llm.getOpenai().getEmbeddingModel();
            this.embeddingBaseUrl = llm.getOpenai().getEmbeddingBaseUrl();
        } else {
            this.configuredMode = rawMode;
            this.provider = "dashscope";
            this.apiKey = "";
            this.baseUrl = llm.getDashscope().getBaseUrl();
            this.model = llm.getDashscope().getModel();
            this.embeddingModel = llm.getDashscope().getEmbeddingModel();
            this.embeddingBaseUrl = llm.getDashscope().getBaseUrl();
        }
    }

    public Map<String, Object> getPublicConfig() {
        lock.readLock().lock();
        try {
            String effective = resolveEffectiveModeLocked();
            boolean validKey = isValidKey(apiKey);
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("mode", configuredMode);
            map.put("configuredMode", configuredMode);
            map.put("effectiveMode", effective);
            map.put("provider", "mock".equals(effective) ? provider : provider);
            map.put("activeProvider", "mock".equals(effective) ? "mock" : provider);
            map.put("configuredProvider", provider);
            map.put("hasApiKey", validKey);
            map.put("apiKeyConfigured", validKey);
            map.put("apiKeyMasked", maskKey(apiKey));
            map.put("baseUrl", baseUrl);
            map.put("model", model);
            map.put("embeddingModel", embeddingModel);
            map.put("embeddingDimensions", embeddingDimensions);
            return map;
        } finally {
            lock.readLock().unlock();
        }
    }

    public Map<String, Object> updateConfig(Map<String, Object> req) {
        lock.writeLock().lock();
        try {
            if (req.containsKey("mode") && req.get("mode") != null) {
                this.configuredMode = normalizeMode(String.valueOf(req.get("mode")));
            }
            if (req.containsKey("provider") && req.get("provider") != null) {
                String p = String.valueOf(req.get("provider")).trim().toLowerCase();
                if ("dashscope".equals(p) || "openai".equals(p)) {
                    this.provider = p;
                }
            }
            if (req.containsKey("apiKey") && req.get("apiKey") != null) {
                String incoming = String.valueOf(req.get("apiKey")).trim();
                // 避免前端回填脱敏串覆盖原 Key
                if (!incoming.contains("****")) {
                    this.apiKey = incoming;
                }
            }
            if (req.containsKey("baseUrl") && req.get("baseUrl") != null) {
                String u = String.valueOf(req.get("baseUrl")).trim();
                if (StringUtils.hasText(u)) {
                    this.baseUrl = u;
                    if (!req.containsKey("embeddingBaseUrl")) {
                        this.embeddingBaseUrl = u;
                    }
                }
            }
            if (req.containsKey("model") && req.get("model") != null) {
                String m = String.valueOf(req.get("model")).trim();
                if (StringUtils.hasText(m)) {
                    this.model = m;
                }
            }
            if (req.containsKey("embeddingModel") && req.get("embeddingModel") != null) {
                String em = String.valueOf(req.get("embeddingModel")).trim();
                if (StringUtils.hasText(em)) {
                    this.embeddingModel = em;
                }
            }
            if (req.containsKey("embeddingBaseUrl") && req.get("embeddingBaseUrl") != null) {
                String eu = String.valueOf(req.get("embeddingBaseUrl")).trim();
                if (StringUtils.hasText(eu)) {
                    this.embeddingBaseUrl = eu;
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
        return getPublicConfig();
    }

    public boolean isRealModeActive() {
        lock.readLock().lock();
        try {
            return "real".equals(resolveEffectiveModeLocked());
        } finally {
            lock.readLock().unlock();
        }
    }

    public String getActiveModelSignature() {
        lock.readLock().lock();
        try {
            String eff = resolveEffectiveModeLocked();
            if ("mock".equals(eff)) {
                return "deterministic-demo-v1";
            }
            return provider + ":" + model;
        } finally {
            lock.readLock().unlock();
        }
    }

    public int getEmbeddingDimensions() {
        return embeddingDimensions;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public Optional<Model> createChatModel(double temperature) {
        lock.readLock().lock();
        try {
            if (!"real".equals(resolveEffectiveModeLocked())) {
                return Optional.empty();
            }
            GenerateOptions options = GenerateOptions.builder()
                    .temperature(temperature)
                    .build();
            if ("dashscope".equals(provider) && (baseUrl == null || !baseUrl.contains("compatible-mode"))) {
                return Optional.of(
                        DashScopeChatModel.builder()
                                .apiKey(apiKey)
                                .baseUrl(baseUrl)
                                .modelName(model)
                                .stream(false)
                                .defaultOptions(options)
                                .build()
                );
            }
            return Optional.of(
                    OpenAIChatModel.builder()
                            .apiKey(apiKey)
                            .baseUrl(baseUrl)
                            .modelName(model)
                            .stream(false)
                            .generateOptions(options)
                            .build()
            );
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<EmbeddingModel> createEmbeddingModel() {
        lock.readLock().lock();
        try {
            if (!"real".equals(resolveEffectiveModeLocked())) {
                return Optional.empty();
            }
            if ("dashscope".equals(provider)) {
                return Optional.of(
                        DashScopeTextEmbedding.builder()
                                .apiKey(apiKey)
                                .baseUrl(embeddingBaseUrl)
                                .modelName(embeddingModel)
                                .dimensions(embeddingDimensions)
                                .build()
                );
            }
            return Optional.of(
                    OpenAITextEmbedding.builder()
                            .apiKey(apiKey)
                            .baseUrl(embeddingBaseUrl)
                            .modelName(embeddingModel)
                            .dimensions(embeddingDimensions)
                            .build()
            );
        } finally {
            lock.readLock().unlock();
        }
    }

    public Optional<ReActAgent> buildReActAgent(
            String name,
            String sysPrompt,
            Toolkit toolkit,
            MiddlewareBase middleware,
            double temperature,
            int maxIters
    ) {
        return createChatModel(temperature).map(chatModel -> {
            ReActAgent.Builder builder = ReActAgent.builder()
                    .name(name)
                    .sysPrompt(sysPrompt)
                    .model(chatModel)
                    .maxIters(maxIters);
            if (toolkit != null) {
                builder.toolkit(toolkit);
            }
            if (middleware != null) {
                builder.middleware(middleware);
            }
            return builder.build();
        });
    }

    private String resolveEffectiveModeLocked() {
        if ("mock".equals(configuredMode)) {
            return "mock";
        }
        return isValidKey(apiKey) ? "real" : "mock";
    }

    private static String normalizeMode(String mode) {
        if (!StringUtils.hasText(mode)) {
            return "auto";
        }
        String m = mode.trim().toLowerCase();
        return switch (m) {
            case "mock" -> "mock";
            case "real", "dashscope", "openai" -> "real";
            default -> "auto";
        };
    }

    private static boolean isValidKey(String key) {
        if (!StringUtils.hasText(key)) {
            return false;
        }
        String t = key.trim();
        return !t.startsWith("你的") && !"YOUR_API_KEY".equalsIgnoreCase(t) && t.length() >= 8;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String maskKey(String key) {
        if (!isValidKey(key)) {
            return "";
        }
        if (key.length() <= 8) {
            return "****";
        }
        return key.substring(0, 4) + "****" + key.substring(key.length() - 4);
    }
}
