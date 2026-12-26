package com.kgbuilder.agent;

import com.kgbuilder.config.KgProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;

/**
 * 运行态 LLM & AgentScope 2.0.5 模型配置管理器。
 * - 支持热切 mode (auto/real/mock)、provider (dashscope/openai)、apiKey/baseUrl/model（仅存内存，绝不落盘）；
 * - DashScope 统一走官方 OpenAI 兼容协议端点 (https://dashscope.aliyuncs.com/compatible-mode/v1) 接入 AgentScope OpenAIChatModel，
 *   彻底规避原 DashScopeChatModel HTTP 400 及缺失可选 dashscope-sdk-java 类的问题；
 * - 内置运行态配置变更版本号，供 EmbeddingClient 等组件在热更新配置时立即重置熔断器。
 */
@Service
public class RuntimeLlmConfigService {

    public static final String DASHSCOPE_COMPAT_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private static final Pattern SECRET_PATTERN = Pattern.compile("sk-[A-Za-z0-9_\\-]{6,}");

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
    private long configRevision = 1L;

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
            this.baseUrl = normalizeDashScopeCompatUrl(llm.getDashscope().getBaseUrl());
            this.model = llm.getDashscope().getModel();
            this.embeddingModel = llm.getDashscope().getEmbeddingModel();
            this.embeddingBaseUrl = this.baseUrl;
        } else if ("openai".equalsIgnoreCase(llm.getMode()) || ("auto".equals(rawMode) && hasOa)) {
            this.configuredMode = "openai".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "openai";
            this.apiKey = safeTrim(llm.getOpenai().getApiKey());
            this.baseUrl = safeTrim(llm.getOpenai().getBaseUrl());
            this.model = llm.getOpenai().getModel();
            this.embeddingModel = llm.getOpenai().getEmbeddingModel();
            this.embeddingBaseUrl = safeTrim(llm.getOpenai().getEmbeddingBaseUrl());
        } else {
            this.configuredMode = rawMode;
            this.provider = "dashscope";
            this.apiKey = "";
            this.baseUrl = DASHSCOPE_COMPAT_BASE_URL;
            this.model = llm.getDashscope().getModel();
            this.embeddingModel = llm.getDashscope().getEmbeddingModel();
            this.embeddingBaseUrl = DASHSCOPE_COMPAT_BASE_URL;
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
            map.put("provider", provider);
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
                if (!incoming.contains("****")) {
                    this.apiKey = incoming;
                }
            }
            if (req.containsKey("baseUrl") && req.get("baseUrl") != null) {
                String u = String.valueOf(req.get("baseUrl")).trim();
                if (StringUtils.hasText(u)) {
                    this.baseUrl = "dashscope".equals(this.provider) ? normalizeDashScopeCompatUrl(u) : u;
                    if (!req.containsKey("embeddingBaseUrl")) {
                        this.embeddingBaseUrl = this.baseUrl;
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
                    this.embeddingBaseUrl = "dashscope".equals(this.provider) ? normalizeDashScopeCompatUrl(eu) : eu;
                }
            }
            this.configRevision++;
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

    public long getConfigRevision() {
        lock.readLock().lock();
        try {
            return configRevision;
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

    /**
     * 供 EmbeddingClient 直接读取的轻量不可变快照（避免在外部泄漏配置锁）。
     */
    public Optional<EmbeddingEndpointConfig> getEmbeddingEndpointConfig() {
        lock.readLock().lock();
        try {
            if (!"real".equals(resolveEffectiveModeLocked())) {
                return Optional.empty();
            }
            String effectiveUrl = StringUtils.hasText(embeddingBaseUrl) ? embeddingBaseUrl : baseUrl;
            if ("dashscope".equals(provider)) {
                effectiveUrl = normalizeDashScopeCompatUrl(effectiveUrl);
            }
            if (!StringUtils.hasText(effectiveUrl) || !isValidKey(apiKey)) {
                return Optional.empty();
            }
            return Optional.of(new EmbeddingEndpointConfig(
                    provider,
                    effectiveUrl,
                    apiKey,
                    StringUtils.hasText(embeddingModel) ? embeddingModel : "text-embedding-v3",
                    embeddingDimensions,
                    configRevision
            ));
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 统一通过 AgentScope 2.0.5 OpenAIChatModel 对接 DashScope 兼容模式及所有 OpenAI 兼容模型。
     */
    public Optional<Model> createChatModel(double temperature) {
        lock.readLock().lock();
        try {
            if (!"real".equals(resolveEffectiveModeLocked())) {
                return Optional.empty();
            }
            String effectiveBaseUrl = "dashscope".equals(provider)
                    ? normalizeDashScopeCompatUrl(baseUrl)
                    : normalizeOpenAiBaseUrl(baseUrl);
            GenerateOptions options = GenerateOptions.builder()
                    .temperature(temperature)
                    .build();
            return Optional.of(
                    OpenAIChatModel.builder()
                            .apiKey(apiKey)
                            .baseUrl(effectiveBaseUrl)
                            .modelName(model)
                            .stream(false)
                            .generateOptions(options)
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

    /**
     * 安全截断并脱敏异常摘要，严禁将任何 API Key 输出到日志或前端 Trace。
     */
    public static String safeErrorSummary(Throwable ex) {
        if (ex == null) {
            return "unknown error";
        }
        String raw = ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "" : ex.getMessage());
        if (ex.getCause() != null && ex.getCause().getMessage() != null && !raw.contains(ex.getCause().getMessage())) {
            raw += " | cause=" + ex.getCause().getMessage();
        }
        String sanitized = SECRET_PATTERN.matcher(raw).replaceAll("sk-****");
        sanitized = sanitized.replaceAll("\\s+", " ").trim();
        return sanitized.length() <= 220 ? sanitized : sanitized.substring(0, 220) + "...";
    }

    private String resolveEffectiveModeLocked() {
        if ("mock".equals(configuredMode)) {
            return "mock";
        }
        return isValidKey(apiKey) ? "real" : "mock";
    }

    public static String normalizeDashScopeCompatUrl(String url) {
        if (!StringUtils.hasText(url)) {
            return DASHSCOPE_COMPAT_BASE_URL;
        }
        String trimmed = url.trim().replaceAll("/+$", "");
        if (trimmed.contains("dashscope.aliyuncs.com") && !trimmed.contains("/compatible-mode")) {
            return trimmed + "/compatible-mode/v1";
        }
        return trimmed;
    }

    private static String normalizeOpenAiBaseUrl(String url) {
        if (!StringUtils.hasText(url)) {
            return "https://api.deepseek.com/v1";
        }
        return url.trim().replaceAll("/+$", "");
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

    public record EmbeddingEndpointConfig(
            String provider,
            String baseUrl,
            String apiKey,
            String modelName,
            int dimensions,
            long configRevision
    ) {}
}
