package com.kgbuilder.web;

import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.model.dto.ExtractionProfileDto;
import com.kgbuilder.workflow.ProjectService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> listProjects() {
        return ApiResponse.ok(projectService.listProjects());
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> createProject(@RequestBody Map<String, Object> req) {
        return ApiResponse.ok(projectService.createProject(req));
    }

    @DeleteMapping("/{projectId}")
    public ApiResponse<Map<String, Object>> deleteProject(@PathVariable Long projectId) {
        return ApiResponse.ok(projectService.deleteProject(projectId));
    }

    @GetMapping("/{projectId}/extraction-profile")
    public ApiResponse<ExtractionProfileDto> getExtractionProfile(@PathVariable Long projectId) {
        return ApiResponse.ok(projectService.getExtractionProfile(projectId));
    }

    @PutMapping("/{projectId}/extraction-profile")
    public ApiResponse<Map<String, Object>> updateExtractionProfile(
            @PathVariable Long projectId,
            @RequestBody ExtractionProfileDto profile
    ) {
        return ApiResponse.ok(projectService.updateExtractionProfile(projectId, profile));
    }
}
