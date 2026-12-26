package com.kgbuilder.document;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kgbuilder.common.BizException;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.config.KgProperties;
import com.kgbuilder.model.dto.ExtractionProfileDto;
import com.kgbuilder.model.entity.KgDocument;
import com.kgbuilder.model.entity.KgDocumentChunk;
import com.kgbuilder.model.entity.KgProject;
import com.kgbuilder.model.mapper.KgDocumentChunkMapper;
import com.kgbuilder.model.mapper.KgDocumentMapper;
import com.kgbuilder.model.mapper.KgProjectMapper;
import com.kgbuilder.store.vector.PgVectorStoreService;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@Service
public class DocumentService {

    private final KgProjectMapper projectMapper;
    private final KgDocumentMapper documentMapper;
    private final KgDocumentChunkMapper chunkMapper;
    private final DocumentParser documentParser;
    private final AnchoredTextChunker chunker;
    private final PgVectorStoreService vectorStoreService;
    private final KgProperties properties;

    public DocumentService(
            KgProjectMapper projectMapper,
            KgDocumentMapper documentMapper,
            KgDocumentChunkMapper chunkMapper,
            DocumentParser documentParser,
            AnchoredTextChunker chunker,
            PgVectorStoreService vectorStoreService,
            KgProperties properties
    ) {
        this.projectMapper = projectMapper;
        this.documentMapper = documentMapper;
        this.chunkMapper = chunkMapper;
        this.documentParser = documentParser;
        this.chunker = chunker;
        this.vectorStoreService = vectorStoreService;
        this.properties = properties;
    }

    public List<Map<String, Object>> uploadDocuments(Long projectId, List<MultipartFile> files) {
        KgProject project = requireProject(projectId);
        if (files == null || files.isEmpty()) {
            throw BizException.badRequest("请至少选择 1 份文档上传（支持 MD/TXT/PDF/DOCX）");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                continue;
            }
            try {
                KgDocument doc = ingestBytes(project, file.getOriginalFilename(), file.getBytes());
                results.add(toDocumentVo(doc));
            } catch (BizException ex) {
                throw ex;
            } catch (Exception ex) {
                throw BizException.badRequest("读取上传文件失败：" + file.getOriginalFilename() + " - " + ex.getMessage());
            }
        }
        return results;
    }

    public List<Map<String, Object>> loadSampleDocuments(Long projectId) {
        KgProject project = requireProject(projectId);
        Path samplesDir = resolveSamplesDir();
        if (samplesDir == null || !Files.isDirectory(samplesDir)) {
            throw BizException.notFound("未找到样例文档目录（已检查 " + properties.getSamples().getDir() + " 及 ./samples）");
        }

        List<Path> sampleFiles;
        try (Stream<Path> stream = Files.list(samplesDir)) {
            sampleFiles = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.endsWith(".md") || n.endsWith(".txt");
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (Exception ex) {
            throw BizException.badRequest("扫描样例目录失败：" + ex.getMessage());
        }

        if (sampleFiles.isEmpty()) {
            throw BizException.notFound("样例目录下没有可导入的 Markdown/TXT 文档");
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Path p : sampleFiles) {
            try {
                byte[] bytes = Files.readAllBytes(p);
                KgDocument doc = ingestBytes(project, p.getFileName().toString(), bytes);
                results.add(toDocumentVo(doc));
            } catch (Exception ex) {
                throw BizException.badRequest("加载样例文档失败：" + p.getFileName() + " - " + ex.getMessage());
            }
        }
        return results;
    }

    public List<Map<String, Object>> listDocuments(Long projectId) {
        requireProject(projectId);
        List<KgDocument> docs = documentMapper.selectList(
                new LambdaQueryWrapper<KgDocument>()
                        .eq(KgDocument::getProjectId, projectId)
                        .orderByAsc(KgDocument::getId)
        );
        return docs.stream().map(this::toDocumentVo).toList();
    }

    public List<Map<String, Object>> listChunks(Long docId, Integer chunkIndex, Integer page) {
        KgDocument doc = documentMapper.selectById(docId);
        if (doc == null) {
            throw BizException.notFound("文档不存在：id=" + docId);
        }
        LambdaQueryWrapper<KgDocumentChunk> qw = new LambdaQueryWrapper<KgDocumentChunk>()
                .eq(KgDocumentChunk::getDocumentId, docId)
                .orderByAsc(KgDocumentChunk::getChunkIndex);
        if (chunkIndex != null) {
            qw.eq(KgDocumentChunk::getChunkIndex, chunkIndex);
        }
        if (page != null) {
            qw.le(KgDocumentChunk::getPageStart, page).ge(KgDocumentChunk::getPageEnd, page);
        }
        List<KgDocumentChunk> chunks = chunkMapper.selectList(qw);
        List<Map<String, Object>> result = new ArrayList<>();
        for (KgDocumentChunk c : chunks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("documentId", c.getDocumentId());
            m.put("filename", doc.getFilename());
            m.put("chunkIndex", c.getChunkIndex());
            m.put("pageStart", c.getPageStart());
            m.put("pageEnd", c.getPageEnd());
            m.put("lineStart", c.getLineStart());
            m.put("lineEnd", c.getLineEnd());
            m.put("content", c.getContent());
            m.put("hasEmbedding", vectorStoreService.hasChunkEmbedding(c.getId()));
            result.add(m);
        }
        return result;
    }

    public List<KgDocument> getProjectDocuments(Long projectId, List<Long> documentIds) {
        LambdaQueryWrapper<KgDocument> qw = new LambdaQueryWrapper<KgDocument>()
                .eq(KgDocument::getProjectId, projectId)
                .orderByAsc(KgDocument::getId);
        if (documentIds != null && !documentIds.isEmpty()) {
            qw.in(KgDocument::getId, documentIds);
        }
        return documentMapper.selectList(qw);
    }

    public List<KgDocumentChunk> getChunksByDocumentId(Long docId) {
        return chunkMapper.selectList(
                new LambdaQueryWrapper<KgDocumentChunk>()
                        .eq(KgDocumentChunk::getDocumentId, docId)
                        .orderByAsc(KgDocumentChunk::getChunkIndex)
        );
    }

    private KgDocument ingestBytes(KgProject project, String filename, byte[] bytes) {
        DocumentParser.ParsedDocument parsed = documentParser.parse(filename, bytes);
        String sha256 = JsonUtils.sha256(parsed.rawText());

        // 幂等去重：同项目同 SHA-256 文档已存在且已完成向量化则直接复用
        KgDocument existing = documentMapper.selectOne(
                new LambdaQueryWrapper<KgDocument>()
                        .eq(KgDocument::getProjectId, project.getId())
                        .eq(KgDocument::getContentSha256, sha256)
                        .last("LIMIT 1")
        );
        if (existing != null && "READY".equalsIgnoreCase(existing.getVectorStatus()) && existing.getChunkCount() > 0) {
            return existing;
        }

        ExtractionProfileDto profile = JsonUtils.fromJson(
                project.getExtractionProfileJson(),
                ExtractionProfileDto.class,
                new ExtractionProfileDto()
        );
        List<AnchoredTextChunker.AnchoredChunk> chunks = chunker.chunk(
                parsed,
                profile.getChunkSize() > 0 ? profile.getChunkSize() : 900,
                profile.getChunkOverlap() >= 0 ? profile.getChunkOverlap() : 150
        );

        OffsetDateTime now = OffsetDateTime.now();
        KgDocument doc;
        if (existing != null) {
            doc = existing;
            chunkMapper.delete(new LambdaQueryWrapper<KgDocumentChunk>().eq(KgDocumentChunk::getDocumentId, doc.getId()));
        } else {
            doc = new KgDocument();
            doc.setProjectId(project.getId());
            doc.setCreatedAt(now);
        }
        doc.setFilename(parsed.filename());
        doc.setFileType(parsed.fileType());
        doc.setContentSha256(sha256);
        doc.setCharCount(parsed.rawText().length());
        doc.setChunkCount(chunks.size());
        doc.setVectorStatus("INDEXING");
        doc.setRawText(parsed.rawText());
        doc.setUpdatedAt(now);

        if (doc.getId() == null) {
            documentMapper.insert(doc);
        } else {
            documentMapper.updateById(doc);
        }

        for (AnchoredTextChunker.AnchoredChunk ac : chunks) {
            KgDocumentChunk entity = new KgDocumentChunk();
            entity.setProjectId(project.getId());
            entity.setDocumentId(doc.getId());
            entity.setChunkIndex(ac.chunkIndex());
            entity.setPageStart(ac.pageStart());
            entity.setPageEnd(ac.pageEnd());
            entity.setLineStart(ac.lineStart());
            entity.setLineEnd(ac.lineEnd());
            entity.setContent(ac.content());
            entity.setCreatedAt(now);
            chunkMapper.insert(entity);
            vectorStoreService.updateChunkEmbedding(entity.getId(), ac.content());
        }

        doc.setVectorStatus("READY");
        doc.setUpdatedAt(OffsetDateTime.now());
        documentMapper.updateById(doc);
        return doc;
    }

    private Path resolveSamplesDir() {
        List<Path> candidates = List.of(
                Path.of(properties.getSamples().getDir()),
                Path.of("samples"),
                Path.of("../samples"),
                Path.of("F:/WorkSpace/Project/kg-auto-builder-agent/samples")
        );
        for (Path p : candidates) {
            Path norm = p.toAbsolutePath().normalize();
            if (Files.isDirectory(norm)) {
                return norm;
            }
        }
        return null;
    }

    private KgProject requireProject(Long projectId) {
        KgProject project = projectMapper.selectById(projectId);
        if (project == null) {
            throw BizException.notFound("项目不存在：projectId=" + projectId);
        }
        return project;
    }

    private Map<String, Object> toDocumentVo(KgDocument doc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", doc.getId());
        m.put("projectId", doc.getProjectId());
        m.put("filename", doc.getFilename());
        m.put("fileType", doc.getFileType());
        m.put("contentSha256", doc.getContentSha256());
        m.put("charCount", doc.getCharCount());
        m.put("chunkCount", doc.getChunkCount());
        m.put("vectorStatus", doc.getVectorStatus());
        m.put("createdAt", doc.getCreatedAt());
        return m;
    }
}
