package com.kgbuilder.store.vector;

import com.kgbuilder.agent.RuntimeLlmConfigService;
import io.agentscope.core.embedding.EmbeddingModel;
import io.agentscope.core.message.TextBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 1024 维向量生成客户端：
 * - real 模式下优先调用 AgentScope 2.0.5 EmbeddingModel（DashScope / OpenAI），并自动对齐至 1024 维；
 * - mock 模式或远端调用异常时，自动使用确定性多粒度语义哈希 + 词袋投影（中文单字/双字/三字 + 英文编号 Token）
 *   生成 L2 归一化 1024 维向量，确保真实写入 PostgreSQL vector(1024) 并走 HNSW 余弦检索。
 */
@Component
public class EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingClient.class);
    private static final Pattern ASCII_TOKEN = Pattern.compile("[a-z0-9][a-z0-9_\\-.]{1,32}");

    private final RuntimeLlmConfigService llmConfigService;

    public EmbeddingClient(RuntimeLlmConfigService llmConfigService) {
        this.llmConfigService = llmConfigService;
    }

    public float[] embed(String text) {
        int dims = llmConfigService.getEmbeddingDimensions();
        if (text == null || text.isBlank()) {
            return new float[dims];
        }
        Optional<EmbeddingModel> remoteOpt = llmConfigService.createEmbeddingModel();
        if (remoteOpt.isPresent()) {
            try {
                String truncated = text.length() > 2500 ? text.substring(0, 2500) : text;
                double[] raw = remoteOpt.get()
                        .embed(TextBlock.builder().text(truncated).build())
                        .block(Duration.ofSeconds(15));
                if (raw != null && raw.length > 0) {
                    return alignAndNormalize(raw, dims);
                }
            } catch (Exception ex) {
                log.warn("Remote embedding failed, falling back to deterministic 1024d semantic hash: {}", ex.getMessage());
            }
        }
        return deterministicEmbed(text, dims);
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
     * 抽取中文 2-gram（高权）、3-gram（中权）、1-gram（低权）及英文/数字技术标识符（超高权，如 PCS-A1、EP-01、42MWh），
     * 通过双哈希带符号投影（Feature Hashing / Signed Random Projection）映射到 1024 维后做 L2 归一化。
     */
    public float[] deterministicEmbed(String text, int dims) {
        double[] vec = new double[dims];
        String normalized = text.toLowerCase(Locale.ROOT);

        // 1. 提取技术编号 / 英文词项（如 pcs-a1, ep-01, bms-s1, 110kv, 42mwh）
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

        // 2. 提取连续中文片段并生成 1/2/3-gram 特征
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
        if (raw.length >= dims) {
            System.arraycopy(raw, 0, aligned, 0, dims);
        } else {
            System.arraycopy(raw, 0, aligned, 0, raw.length);
        }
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
