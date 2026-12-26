package com.kgbuilder.store.vector;

import com.fasterxml.jackson.databind.JsonNode;
import com.kgbuilder.agent.RuntimeLlmConfigService;
import com.kgbuilder.common.JsonUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1024 维向量生成客户端（P0-1 零阻塞加固版）：
 * - real 模式下直接通过标准 HttpClient 调用 OpenAI 兼容 Embeddings 接口（DashScope 走
 *   https://dashscope.aliyuncs.com/compatible-mode/v1/embeddings，彻底不依赖缺失的 dashscope-sdk-java）；
 * - 强制 5 秒短超时 + 捕获 Throwable + 60 秒进程级熔断冷却（配置热更新时自动复位），
 *   任意网络/鉴权/4xx 异常首次触发后立即熔断，后续切片 0ms 瞬切本地 1024 维确定性语义哈希向量，绝不逐切片卡死。
 */
@Component
public class EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingClient.class);
    private static final Pattern ASCII_TOKEN = Pattern.compile("[a-z0-9][a-z0-9_\\-.]{1,32}");
    private static final long CIRCUIT_COOLDOWN_MS = 60_000L;

    private final RuntimeLlmConfigService llmConfigService;
    private final HttpClient httpClient;

    private volatile long circuitOpenUntilMs = 0L;
    private volatile long circuitConfigRevision = -1L;

    public EmbeddingClient(RuntimeLlmConfigService llmConfigService) {
        this.llmConfigService = llmConfigService;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(4))
                .build();
    }

    public float[] embed(String text) {
        int dims = llmConfigService.getEmbeddingDimensions();
        if (text == null || text.isBlank()) {
            return new float[dims];
        }

        Optional<RuntimeLlmConfigService.EmbeddingEndpointConfig> cfgOpt = llmConfigService.getEmbeddingEndpointConfig();
        if (cfgOpt.isPresent()) {
            RuntimeLlmConfigService.EmbeddingEndpointConfig cfg = cfgOpt.get();
            long now = System.currentTimeMillis();
            boolean breakerActive = (cfg.configRevision() == circuitConfigRevision) && (now < circuitOpenUntilMs);
            if (!breakerActive) {
                try {
                    float[] remote = callOpenAiCompatEmbeddings(cfg, text);
                    if (remote != null && remote.length == dims) {
                        return remote;
                    }
                    tripCircuit(cfg.configRevision(), "Embedding response empty or dimension mismatch");
                } catch (Throwable ex) {
                    tripCircuit(cfg.configRevision(), RuntimeLlmConfigService.safeErrorSummary(ex));
                }
            }
        }
        return deterministicEmbed(text, dims);
    }

    private float[] callOpenAiCompatEmbeddings(RuntimeLlmConfigService.EmbeddingEndpointConfig cfg, String text) throws Exception {
        String endpoint = resolveEmbeddingsEndpoint(cfg.baseUrl());
        String input = text.length() > 2000 ? text.substring(0, 2000) : text;

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", cfg.modelName());
        body.put("input", input);
        body.put("dimensions", cfg.dimensions());
        body.put("encoding_format", "float");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + cfg.apiKey())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JsonUtils.toJson(body), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String errBody = response.body() == null ? "" : response.body().replaceAll("\\s+", " ").trim();
            if (errBody.length() > 180) {
                errBody = errBody.substring(0, 180) + "...";
            }
            throw new IllegalStateException("HTTP " + response.statusCode() + " from " + endpoint + ": " + errBody);
        }

        JsonNode root = JsonUtils.mapper().readTree(response.body());
        JsonNode vecNode = root.path("data").path(0).path("embedding");
        if (!vecNode.isArray() || vecNode.isEmpty()) {
            throw new IllegalStateException("Missing data[0].embedding in response");
        }
        double[] raw = new double[vecNode.size()];
        for (int i = 0; i < vecNode.size(); i++) {
            raw[i] = vecNode.get(i).asDouble();
        }
        return alignAndNormalize(raw, cfg.dimensions());
    }

    private void tripCircuit(long revision, String reason) {
        this.circuitConfigRevision = revision;
        this.circuitOpenUntilMs = System.currentTimeMillis() + CIRCUIT_COOLDOWN_MS;
        log.warn("Remote embedding failed ({}); circuit breaker opened for 60s, switching immediately to 1024d deterministic semantic vector.", reason);
    }

    private String resolveEmbeddingsEndpoint(String baseUrl) {
        String clean = baseUrl == null ? "" : baseUrl.trim().replaceAll("/+$", "");
        if (clean.endsWith("/embeddings")) {
            return clean;
        }
        if (clean.endsWith("/v1")) {
            return clean + "/embeddings";
        }
        return clean + "/v1/embeddings";
    }

    public String toPgVectorLiteral(float[] vec) {
        StringBuilder sb = new StringBuilder(vec.length * 9 + 2);
        sb.append('[');
        for (int i = 0; i < vec.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.6f", vec[i]));
        }
        sb.append(']');
        return sb.toString();
    }

    /**
     * 确定性 1024 维语义哈希向量：
     * 抽取中文 1/2/3/4-gram 及英文/数字技术标识符（如 PCS-A1、EP-01、42MWh），
     * 经双哈希带符号投影至 1024 维后 L2 归一化，真实写入 PostgreSQL vector(1024) HNSW 索引。
     */
    public float[] deterministicEmbed(String text, int dims) {
        double[] vec = new double[dims];
        String normalized = text.toLowerCase(Locale.ROOT);

        Matcher m = ASCII_TOKEN.matcher(normalized);
        while (m.find()) {
            String tok = m.group();
            addFeature(vec, "tok:" + tok, 3.2);
            if (tok.contains("-")) {
                for (String part : tok.split("-")) {
                    if (part.length() >= 2) {
                        addFeature(vec, "sub:" + part, 1.8);
                    }
                }
            }
        }

        List<String> cjkRuns = extractCjkRuns(normalized);
        for (String run : cjkRuns) {
            int len = run.length();
            for (int i = 0; i < len; i++) {
                addFeature(vec, "c1:" + run.charAt(i), 0.7);
                if (i + 2 <= len) {
                    addFeature(vec, "c2:" + run.substring(i, i + 2), 2.4);
                }
                if (i + 3 <= len) {
                    addFeature(vec, "c3:" + run.substring(i, i + 3), 2.0);
                }
                if (i + 4 <= len) {
                    addFeature(vec, "c4:" + run.substring(i, i + 4), 1.6);
                }
            }
        }

        return normalize(vec);
    }

    private void addFeature(double[] vec, String feature, double weight) {
        int h1 = murmurMix(feature.hashCode());
        int h2 = murmurMix(feature.hashCode() * 31 + 0x9E3779B9);
        int idx1 = Math.floorMod(h1, vec.length);
        int idx2 = Math.floorMod(h2, vec.length);
        double sign1 = ((h1 >>> 31) == 0) ? 1.0 : -1.0;
        double sign2 = ((h2 >>> 31) == 0) ? 1.0 : -1.0;
        vec[idx1] += sign1 * weight;
        vec[idx2] += sign2 * (weight * 0.5);
    }

    private int murmurMix(int h) {
        h ^= (h >>> 16);
        h *= 0x85ebca6b;
        h ^= (h >>> 13);
        h *= 0xc2b2ae35;
        h ^= (h >>> 16);
        return h;
    }

    private List<String> extractCjkRuns(String text) {
        List<String> runs = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u4e00' && c <= '\u9fff') {
                cur.append(c);
            } else if (!cur.isEmpty()) {
                runs.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (!cur.isEmpty()) {
            runs.add(cur.toString());
        }
        return runs;
    }

    private float[] alignAndNormalize(double[] raw, int dims) {
        double[] aligned = new double[dims];
        System.arraycopy(raw, 0, aligned, 0, Math.min(raw.length, dims));
        return normalize(aligned);
    }

    private float[] normalize(double[] vec) {
        double normSq = 0.0;
        for (double v : vec) {
            normSq += v * v;
        }
        float[] out = new float[vec.length];
        if (normSq <= 1e-12) {
            out[0] = 1.0f;
            return out;
        }
        double inv = 1.0 / Math.sqrt(normSq);
        for (int i = 0; i < vec.length; i++) {
            out[i] = (float) (vec[i] * inv);
        }
        return out;
    }
}
