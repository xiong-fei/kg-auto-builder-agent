package com.kgbuilder.agent;

import com.kgbuilder.config.KgProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.regex.Pattern;

/**
 * 运行态 LLM & AgentScope 2.0.5 模型配置管理器。
 * - 默认优先级：DeepSeek 分组 (DEEPSEEK_API_KEY) > OpenAI 兼容 (OPENAI_API_KEY) > DashScope (DASHSCOPE_API_KEY) > 本地兜底；
 * - 统一通过 AgentScope 2.0.5 OpenAIChatModel 对接 DeepSeek / OpenAI 兼容 / DashScope compatible-mode；
 * - 独立区分 Chat 模型模式与 Embedding 模式（DeepSeek 分组无 /embeddings 端点时自动 0ms 走本地 1024 维语义向量，不触发 404/400）；
 * - 全部运行态热更新仅存内存，严禁打印或落盘明文 API Key。
 */
@Service
public class RuntimeLlmConfigService {

    private static final Logger log = LoggerFactory.getLogger(RuntimeLlmConfigService.class);
    public static final String DASHSCOPE_COMPAT_BASE_URL = "https://dashscope.aliyuncs.com/compatible-mode/v1";
    private static final Pattern SECRET_PATTERN = Pattern.compile("(?:sk|magp)[A-Za-z0-9_\\-]{4,}");

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final int embeddingDimensions;
    private final int timeoutSeconds;

    private String configuredMode;
    private String embeddingMode;
    private String provider;
    private String apiKey;
    private String baseUrl;
    private String model;
    private String embeddingModel;
    private String embeddingBaseUrl;
    private String embeddingApiKey;
    private long configRevision = 1L;

    public RuntimeLlmConfigService(KgProperties properties) {
        KgProperties.Llm llm = properties.getLlm();
        this.embeddingDimensions = llm.getEmbeddingDimensions() > 0 ? llm.getEmbeddingDimensions() : 1024;
        this.timeoutSeconds = llm.getTimeoutSeconds() > 0 ? llm.getTimeoutSeconds() : 120;
        this.embeddingMode = normalizeEmbeddingMode(llm.getEmbeddingMode());

        String rawMode = normalizeMode(llm.getMode());
        boolean hasDeepSeek = isValidKey(llm.getDeepseek().getApiKey());
        boolean hasOpenAi = isValidKey(llm.getOpenai().getApiKey());
        boolean hasDashScope = isValidKey(llm.getDashscope().getApiKey());

        // 优先级 1：DeepSeek 分组（最高优先级，避免被宿主机失效的 DASHSCOPE_API_KEY 抢占）
        if ("deepseek".equalsIgnoreCase(llm.getMode()) || (!"mock".equals(rawMode) && hasDeepSeek)) {
            this.configuredMode = "deepseek".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "deepseek";
            this.apiKey = safeTrim(llm.getDeepseek().getApiKey());
            this.baseUrl = normalizeOpenAiBaseUrl(llm.getDeepseek().getBaseUrl());
            this.model = StringUtils.hasText(llm.getDeepseek().getModel()) ? llm.getDeepseek().getModel().trim() : "deepseek-chat";
            this.embeddingModel = "local-1024d";
            this.embeddingBaseUrl = "";
            this.embeddingApiKey = "";
        }
        // 优先级 2：OpenAI 兼容接口
        else if ("openai".equalsIgnoreCase(llm.getMode()) || (!"mock".equals(rawMode) && hasOpenAi)) {
            this.configuredMode = "openai".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "openai";
            this.apiKey = safeTrim(llm.getOpenai().getApiKey());
            this.baseUrl = normalizeOpenAiBaseUrl(llm.getOpenai().getBaseUrl());
            this.model = llm.getOpenai().getModel();
            this.embeddingModel = llm.getOpenai().getEmbeddingModel();
            this.embeddingBaseUrl = safeTrim(llm.getOpenai().getEmbeddingBaseUrl());
            this.embeddingApiKey = isValidKey(llm.getOpenai().getEmbeddingApiKey())
                    ? safeTrim(llm.getOpenai().getEmbeddingApiKey()) : this.apiKey;
        }
        // 优先级 3：DashScope（仅在 DeepSeek 与 OpenAI 均未配置时使用）
        else if ("dashscope".equalsIgnoreCase(llm.getMode()) || (!"mock".equals(rawMode) && hasDashScope)) {
            this.configuredMode = "dashscope".equalsIgnoreCase(llm.getMode()) ? "real" : rawMode;
            this.provider = "dashscope";
            this.apiKey = safeTrim(llm.getDashscope().getApiKey());
            this.baseUrl = normalizeDashScopeCompatUrl(llm.getDashscope().getBaseUrl());
            this.model = llm.getDashscope().getModel();
            this.embeddingModel = llm.getDashscope().getEmbeddingModel();
            this.embeddingBaseUrl = this.baseUrl;
            this.embeddingApiKey = this.apiKey;
        } else {
            this.configuredMode = rawMode;
            this.provider = "deepseek";
            this.apiKey = "";
            this.baseUrl = normalizeOpenAiBaseUrl(llm.getDeepseek().getBaseUrl());
            this.model = llm.getDeepseek().getModel();
            this.embeddingModel = "local-1024d";
            this.embeddingBaseUrl = "";
            this.embeddingApiKey = "";
        }

        log.info("Runtime LLM initialized => chatMode={} (provider={}, model={}, baseUrl={}, key={}) | embeddingMode={}",
                resolveEffectiveModeLocked(), provider, model, baseUrl, maskKey(apiKey), resolveEffectiveEmbeddingModeLocked());
    }

    public Map<String, Object> getPublicConfig() {
        lock.readLock().lock();
        try {
            String effective = resolveEffectiveModeLocked();
            String effectiveEmb = resolveEffectiveEmbeddingModeLocked();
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
            map.put("embeddingMode", embeddingMode);
            map.put("effectiveEmbeddingMode", effectiveEmb);
            map.put("embeddingModel", "local".equals(effectiveEmb) ? "local-1024d" : embeddingModel);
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
            if (req.containsKey("embeddingMode") && req.get("embeddingMode") != null) {
                this.embeddingMode = normalizeEmbeddingMode(String.valueOf(req.get("embeddingMode")));
            }
            if (req.containsKey("provider") && req.get("provider") != null) {
                String p = String.valueOf(req.get("provider")).trim().toLowerCase();
                if ("deepseek".equals(p) || "openai".equals(p) || "dashscope".equals(p)) {
                    this.provider = p;
                }
            }
            if (req.containsKey("apiKey") && req.get("apiKey") != null) {
                String incoming = String.valueOf(req.get("apiKey")).trim();
                if (!incoming.contains("****")) {
                    this.apiKey = incoming;
                    this.embeddingApiKey = incoming;
                }
            }
            if (req.containsKey("baseUrl") && req.get("baseUrl") != null) {
                String u = String.valueOf(req.get("baseUrl")).trim();
                if (StringUtils.hasText(u)) {
                    this.baseUrl = "dashscope".equals(this.provider) ? normalizeDashScopeCompatUrl(u) : normalizeOpenAiBaseUrl(u);
                    if (!req.containsKey("embeddingBaseUrl")) {
                        this.embeddingBaseUrl = "deepseek".equals(this.provider) ? "" : this.baseUrl;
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
                this.embeddingBaseUrl = "dashscope".equals(this.provider) ? normalizeDashScopeCompatUrl(eu) : eu;
            }
            this.configRevision++;
            log.info("Runtime LLM updated => chatMode={} (provider={}, model={}, baseUrl={}, key={}) | embeddingMode={}",
                    resolveEffectiveModeLocked(), provider, model, baseUrl, maskKey(apiKey), resolveEffectiveEmbeddingModeLocked());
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
     * 供 EmbeddingClient 读取的不可变远端配置快照；当使用本地 1024 维模式（如 DeepSeek 分组无 /embeddings）时返回 empty。
     */
    public Optional<EmbeddingEndpointConfig> getEmbeddingEndpointConfig() {
        lock.readLock().lock();
        try {
            if (!"remote".equals(resolveEffectiveEmbeddingModeLocked())) {
                return Optional.empty();
            }
            String effectiveUrl = StringUtils.hasText(embeddingBaseUrl) ? embeddingBaseUrl : baseUrl;
            if ("dashscope".equals(provider)) {
                effectiveUrl = normalizeDashScopeCompatUrl(effectiveUrl);
            }
            String effectiveKey = isValidKey(embeddingApiKey) ? embeddingApiKey : apiKey;
            if (!StringUtils.hasText(effectiveUrl) || !isValidKey(effectiveKey)) {
                return Optional.empty();
            }
            return Optional.of(new EmbeddingEndpointConfig(
                    provider,
                    effectiveUrl,
                    effectiveKey,
                    StringUtils.hasText(embeddingModel) ? embeddingModel : "text-embedding-3-small",
                    embeddingDimensions,
                    configRevision
            ));
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * 统一通过 AgentScope 2.0.5 OpenAIChatModel 对接 DeepSeek 分组、OpenAI 兼容及 DashScope compatible-mode。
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
                    .maxTokens(4096)
                    .build();
            OpenAIChatModel.Builder builder = OpenAIChatModel.builder()
                    .apiKey(apiKey)
                    .baseUrl(effectiveBaseUrl)
                    .modelName(model)
                    .stream(false)
                    .generateOptions(options);
            // 若 baseUrl 已包含 /v1（如 http://127.0.0.1:3425/v1），确保 endpointPath 不重复拼接 /v1/v1
            if (effectiveBaseUrl.endsWith("/v1")) {
                builder.endpointPath("/chat/completions");
            }
            return Optional.of(builder.build());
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
        String sanitized = SECRET_PATTERN.matcher(raw).replaceAll("****");
        sanitized = sanitized.replaceAll("\\s+", " ").trim();
        return sanitized.length() <= 220 ? sanitized : sanitized.substring(0, 220) + "...";
    }

    private String resolveEffectiveModeLocked() {
        if ("mock".equals(configuredMode)) {
            return "mock";
        }
        return isValidKey(apiKey) ? "real" : "mock";
    }

    private String resolveEffectiveEmbeddingModeLocked() {
        if ("local".equals(embeddingMode) || "mock".equals(resolveEffectiveModeLocked())) {
            return "local";
        }
        if ("local-1024d".equalsIgnoreCase(embeddingModel)) {
            return "local";
        }
        // DeepSeek 官方及本地分组代理均不提供 /embeddings 接口，auto 模式下 0ms 直走本地 1024 维语义向量
        if ("auto".equals(embeddingMode) && isEmbeddingsUnsupportedEndpointLocked()) {
            return "local";
        }
        return (StringUtils.hasText(embeddingBaseUrl) || StringUtils.hasText(baseUrl)) && isValidKey(apiKey)
                ? "remote" : "local";
    }

    private boolean isEmbeddingsUnsupportedEndpointLocked() {
        if ("deepseek".equals(provider) && !StringUtils.hasText(embeddingBaseUrl)) {
            return true;
        }
        String url = (StringUtils.hasText(embeddingBaseUrl) ? embeddingBaseUrl : baseUrl).toLowerCase();
        return url.contains("api.deepseek.com") || url.contains("127.0.0.1:3425") || url.contains("localhost:3425");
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
            case "real", "deepseek", "dashscope", "openai" -> "real";
            default -> "auto";
        };
    }

    private static String normalizeEmbeddingMode(String mode) {
        if (!StringUtils.hasText(mode)) {
            return "auto";
        }
        String m = mode.trim().toLowerCase();
        return switch (m) {
            case "local", "mock" -> "local";
            case "remote", "real" -> "remote";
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
