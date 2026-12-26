package com.kgbuilder.workflow;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.kgbuilder.common.BizException;
import com.kgbuilder.common.JsonUtils;
import com.kgbuilder.model.dto.ExtractionProfileDto;
import com.kgbuilder.model.dto.KgSchemaDto;
import com.kgbuilder.model.entity.KgProject;
import com.kgbuilder.model.mapper.KgDocumentMapper;
import com.kgbuilder.model.mapper.KgProjectMapper;
import com.kgbuilder.model.mapper.KgWorkflowRunMapper;
import com.kgbuilder.store.graph.GraphStoreRouter;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ProjectService {

    private final KgProjectMapper projectMapper;
    private final KgDocumentMapper documentMapper;
    private final KgWorkflowRunMapper runMapper;
    private final GraphStoreRouter graphStoreRouter;

    public ProjectService(
            KgProjectMapper projectMapper,
            KgDocumentMapper documentMapper,
            KgWorkflowRunMapper runMapper,
            GraphStoreRouter graphStoreRouter
    ) {
        this.projectMapper = projectMapper;
        this.documentMapper = documentMapper;
        this.runMapper = runMapper;
        this.graphStoreRouter = graphStoreRouter;
    }

    public List<Map<String, Object>> listProjects() {
        List<KgProject> list = projectMapper.selectList(
                new LambdaQueryWrapper<KgProject>().orderByDesc(KgProject::getCreatedAt)
        );
        return list.stream().map(this::toProjectVo).toList();
    }

    public Map<String, Object> createProject(Map<String, Object> req) {
        String name = req.get("name") == null ? "" : String.valueOf(req.get("name")).trim();
        if (name.isBlank()) {
            throw BizException.badRequest("项目名称不能为空");
        }
        String description = req.get("description") == null ? "" : String.valueOf(req.get("description")).trim();
        String domain = req.get("domain") == null || String.valueOf(req.get("domain")).isBlank()
                ? "GENERAL" : String.valueOf(req.get("domain")).trim();
        String storeType = req.get("graphStoreType") == null || String.valueOf(req.get("graphStoreType")).isBlank()
                ? "NEO4J" : String.valueOf(req.get("graphStoreType")).trim().toUpperCase();

        ExtractionProfileDto defaultProfile = new ExtractionProfileDto();
        String profileJson = JsonUtils.toJson(defaultProfile);
        String emptySchemaJson = JsonUtils.toJson(new KgSchemaDto());

        KgProject p = new KgProject();
        p.setName(name);
        p.setDescription(description);
        p.setDomain(domain);
        p.setActiveSchemaJson(emptySchemaJson);
        p.setSchemaVersion(0);
        p.setSchemaHash(JsonUtils.sha256(emptySchemaJson));
        p.setExtractionProfileJson(profileJson);
        p.setProfileHash(JsonUtils.sha256(profileJson));
        p.setGraphStoreType(storeType);
        p.setCreatedAt(OffsetDateTime.now());
        p.setUpdatedAt(OffsetDateTime.now());
        projectMapper.insert(p);
        return toProjectVo(p);
    }

    public Map<String, Object> deleteProject(Long projectId) {
        KgProject project = getProjectOrThrow(projectId);
        graphStoreRouter.resolve(project.getGraphStoreType()).deleteProjectGraph(projectId);
        projectMapper.deleteById(projectId);
        return Map.of("deletedProjectId", projectId);
    }

    public ExtractionProfileDto getExtractionProfile(Long projectId) {
        KgProject project = getProjectOrThrow(projectId);
        return JsonUtils.fromJson(project.getExtractionProfileJson(), ExtractionProfileDto.class, new ExtractionProfileDto());
    }

    public Map<String, Object> updateExtractionProfile(Long projectId, ExtractionProfileDto profile) {
        KgProject project = getProjectOrThrow(projectId);
        ExtractionProfileDto safe = profile != null ? profile : new ExtractionProfileDto();
        String json = JsonUtils.toJson(safe);
        String hash = JsonUtils.sha256(json);
        project.setExtractionProfileJson(json);
        project.setProfileHash(hash);
        project.setUpdatedAt(OffsetDateTime.now());
        projectMapper.updateById(project);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("profile", safe);
        resp.put("profileHash", hash);
        return resp;
    }

    public KgProject getProjectOrThrow(Long projectId) {
        KgProject p = projectMapper.selectById(projectId);
        if (p == null) {
            throw BizException.notFound("项目不存在：projectId=" + projectId);
        }
        return p;
    }

    public Map<String, Object> toProjectVo(KgProject p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("name", p.getName());
        m.put("description", p.getDescription());
        m.put("domain", p.getDomain());
        m.put("schemaVersion", p.getSchemaVersion());
        m.put("schemaHash", p.getSchemaHash());
        m.put("activeSchema", JsonUtils.fromJson(p.getActiveSchemaJson(), KgSchemaDto.class, new KgSchemaDto()));
        m.put("extractionProfile", JsonUtils.fromJson(p.getExtractionProfileJson(), ExtractionProfileDto.class, new ExtractionProfileDto()));
        m.put("profileHash", p.getProfileHash());
        m.put("graphStoreType", p.getGraphStoreType());
        m.put("documentCount", documentMapper.selectCount(
                new LambdaQueryWrapper<com.kgbuilder.model.entity.KgDocument>().eq(com.kgbuilder.model.entity.KgDocument::getProjectId, p.getId())));
        m.put("runCount", runMapper.selectCount(
                new LambdaQueryWrapper<com.kgbuilder.model.entity.KgWorkflowRun>().eq(com.kgbuilder.model.entity.KgWorkflowRun::getProjectId, p.getId())));
        m.put("createdAt", p.getCreatedAt());
        m.put("updatedAt", p.getUpdatedAt());
        return m;
    }
}
