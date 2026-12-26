package com.kgbuilder.store.vector;

import com.kgbuilder.model.dto.GraphDataDto;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PostgreSQL 16 + pgvector 向量存储与 RRF 混合检索服务。
 * 统一通过 JdbcTemplate + CAST(? AS vector) 读写 embedding 列，规避 MyBatis-Plus 向量类型映射问题。
 */
@Service
public class PgVectorStoreService {

    private static final Pattern TERM_PATTERN = Pattern.compile("[A-Za-z0-9_\\-]{2,24}|[\\u4e00-\\u9fff]{2,8}");

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingClient embeddingClient;

    public PgVectorStoreService(JdbcTemplate jdbcTemplate, EmbeddingClient embeddingClient) {
        this.jdbcTemplate = jdbcTemplate;
        this.embeddingClient = embeddingClient;
    }

    public void updateChunkEmbedding(Long chunkId, String content) {
        float[] vector = embeddingClient.embed(content);
        String literal = embeddingClient.toPgVectorLiteral(vector);
        jdbcTemplate.update(
                "UPDATE kg_document_chunk SET embedding = CAST(? AS vector) WHERE id = ?",
                literal,
                chunkId
        );
    }

    public boolean hasChunkEmbedding(Long chunkId) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT embedding IS NOT NULL FROM kg_document_chunk WHERE id = ?",
                Boolean.class,
                chunkId
        );
        return Boolean.TRUE.equals(exists);
    }

    /**
     * 真实 PGVector 余弦相似度 Top-K 召回 + 关键词重叠 RRF 融合。
     */
    public List<GraphDataDto.VectorHit> search(Long projectId, String query, int topK) {
        int limit = Math.max(1, Math.min(topK, 20));
        float[] queryVec = embeddingClient.embed(query);
        String literal = embeddingClient.toPgVectorLiteral(queryVec);

        // 1. 走真实 pgvector <=> 余弦距离 + HNSW 索引召回 Top (limit * 2)
        List<GraphDataDto.VectorHit> vecHits = jdbcTemplate.query(
                """
                SELECT c.id AS chunk_id,
                       c.document_id,
                       d.filename,
                       c.chunk_index,
                       c.page_start,
                       c.line_start,
                       c.line_end,
                       c.content,
                       GREATEST(0.0, LEAST(1.0, 1.0 - (c.embedding <=> CAST(? AS vector)))) AS score
                FROM kg_document_chunk c
                JOIN kg_document d ON d.id = c.document_id
                WHERE c.project_id = ? AND c.embedding IS NOT NULL
                ORDER BY c.embedding <=> CAST(? AS vector)
                LIMIT ?
                """,
                (rs, rowNum) -> {
                    GraphDataDto.VectorHit hit = new GraphDataDto.VectorHit();
                    hit.setChunkId(rs.getLong("chunk_id"));
                    hit.setDocumentId(rs.getLong("document_id"));
                    hit.setFilename(rs.getString("filename"));
                    hit.setChunkIndex(rs.getInt("chunk_index"));
                    hit.setPageStart(rs.getInt("page_start"));
                    hit.setLineStart(rs.getInt("line_start"));
                    hit.setLineEnd(rs.getInt("line_end"));
                    String content = rs.getString("content");
                    hit.setContent(content);
                    hit.setSnippet(buildSnippet(content, query));
                    hit.setScore(round4(rs.getDouble("score")));
                    return hit;
                },
                literal,
                projectId,
                literal,
                limit * 2
        );

        if (vecHits.isEmpty()) {
            return List.of();
        }

        // 2. 轻量关键词重排 + RRF 融合，提升专有名词（如 PCS-A1、EP-01、周明哲）精准度
        List<String> terms = extractQueryTerms(query);
        Map<Long, Double> rrfScores = new HashMap<>();
        for (int i = 0; i < vecHits.size(); i++) {
            GraphDataDto.VectorHit hit = vecHits.get(i);
            double vecRrf = 1.0 / (20.0 + i + 1);
            rrfScores.put(hit.getChunkId(), vecRrf);
        }

        List<GraphDataDto.VectorHit> kwSorted = new ArrayList<>(vecHits);
        kwSorted.sort(Comparator.comparingDouble((GraphDataDto.VectorHit h) -> keywordOverlap(h.getContent(), terms)).reversed());
        for (int i = 0; i < kwSorted.size(); i++) {
            GraphDataDto.VectorHit hit = kwSorted.get(i);
            if (keywordOverlap(hit.getContent(), terms) > 0) {
                rrfScores.merge(hit.getChunkId(), 1.0 / (20.0 + i + 1), Double::sum);
            }
        }

        vecHits.sort((a, b) -> Double.compare(
                rrfScores.getOrDefault(b.getChunkId(), 0.0),
                rrfScores.getOrDefault(a.getChunkId(), 0.0)
        ));

        List<GraphDataDto.VectorHit> top = vecHits.subList(0, Math.min(limit, vecHits.size()));
        for (GraphDataDto.VectorHit hit : top) {
            double kwBonus = Math.min(0.25, keywordOverlap(hit.getContent(), terms) * 0.06);
            hit.setScore(round4(Math.min(0.99, Math.max(hit.getScore(), 0.35) + kwBonus)));
        }
        return top;
    }

    public Map<String, Object> getVectorMetrics(Long projectId) {
        Map<String, Object> metrics = new LinkedHashMap<>();
        try {
            Boolean ext = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')",
                    Boolean.class
            );
            String hnswIndex = jdbcTemplate.query(
                    "SELECT indexname FROM pg_indexes WHERE tablename = 'kg_document_chunk' AND indexdef LIKE '%hnsw%' LIMIT 1",
                    rs -> rs.next() ? rs.getString("indexname") : ""
            );
            Integer docCount;
            Integer chunkCount;
            Integer vectorizedChunkCount;
            if (projectId != null) {
                docCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM kg_document WHERE project_id = ?",
                        Integer.class,
                        projectId
                );
                chunkCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM kg_document_chunk WHERE project_id = ?",
                        Integer.class,
                        projectId
                );
                vectorizedChunkCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM kg_document_chunk WHERE project_id = ? AND embedding IS NOT NULL",
                        Integer.class,
                        projectId
                );
            } else {
                docCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kg_document", Integer.class);
                chunkCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM kg_document_chunk", Integer.class);
                vectorizedChunkCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM kg_document_chunk WHERE embedding IS NOT NULL",
                        Integer.class
                );
            }
            metrics.put("status", "UP");
            metrics.put("connected", true);
            metrics.put("pgvectorEnabled", Boolean.TRUE.equals(ext));
            metrics.put("documentCount", docCount != null ? docCount : 0);
            metrics.put("chunkCount", chunkCount != null ? chunkCount : 0);
            metrics.put("vectorizedChunkCount", vectorizedChunkCount != null ? vectorizedChunkCount : 0);
            metrics.put("embeddingDimensions", 1024);
            metrics.put("hnswIndexName", hnswIndex != null ? hnswIndex : "");
        } catch (Exception ex) {
            metrics.put("status", "DOWN");
            metrics.put("connected", false);
            metrics.put("documentCount", 0);
            metrics.put("chunkCount", 0);
            metrics.put("error", ex.getMessage());
        }
        return metrics;
    }

    private List<String> extractQueryTerms(String query) {
        List<String> terms = new ArrayList<>();
        if (query == null) {
            return terms;
        }
        Matcher m = TERM_PATTERN.matcher(query);
        while (m.find()) {
            String t = m.group().toLowerCase(Locale.ROOT);
            if (!t.isBlank()) {
                terms.add(t);
            }
        }
        return terms;
    }

    private double keywordOverlap(String content, List<String> terms) {
        if (content == null || terms.isEmpty()) {
            return 0.0;
        }
        String lower = content.toLowerCase(Locale.ROOT);
        double score = 0.0;
        for (String term : terms) {
            if (lower.contains(term)) {
                score += term.length() >= 4 ? 2.0 : 1.0;
            }
        }
        return score;
    }

    private String buildSnippet(String content, String query) {
        if (content == null) {
            return "";
        }
        String compact = content.replaceAll("\\s+", " ").trim();
        if (compact.length() <= 220) {
            return compact;
        }
        List<String> terms = extractQueryTerms(query);
        String lower = compact.toLowerCase(Locale.ROOT);
        for (String term : terms) {
            int pos = lower.indexOf(term);
            if (pos >= 0) {
                int start = Math.max(0, pos - 60);
                int end = Math.min(compact.length(), start + 220);
                return (start > 0 ? "..." : "") + compact.substring(start, end) + (end < compact.length() ? "..." : "");
            }
        }
        return compact.substring(0, 220) + "...";
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
