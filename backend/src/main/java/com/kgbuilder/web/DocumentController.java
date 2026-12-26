package com.kgbuilder.web;

import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.document.DocumentService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping("/projects/{projectId}/documents/upload")
    public ApiResponse<List<Map<String, Object>>> uploadDocuments(
            @PathVariable Long projectId,
            @RequestParam(value = "files", required = false) List<MultipartFile> files,
            @RequestParam(value = "file", required = false) MultipartFile singleFile
    ) {
        List<MultipartFile> combined = new ArrayList<>();
        if (files != null) {
            combined.addAll(files);
        }
        if (singleFile != null) {
            combined.add(singleFile);
        }
        return ApiResponse.ok(documentService.uploadDocuments(projectId, combined));
    }

    @PostMapping("/projects/{projectId}/documents/load-samples")
    public ApiResponse<List<Map<String, Object>>> loadSamples(@PathVariable Long projectId) {
        return ApiResponse.ok("样例文档加载并完成 PGVector 1024 维向量化", documentService.loadSampleDocuments(projectId));
    }

    @GetMapping("/projects/{projectId}/documents")
    public ApiResponse<List<Map<String, Object>>> listDocuments(@PathVariable Long projectId) {
        return ApiResponse.ok(documentService.listDocuments(projectId));
    }

    @GetMapping("/documents/{docId}/chunks")
    public ApiResponse<List<Map<String, Object>>> listChunks(
            @PathVariable Long docId,
            @RequestParam(required = false) Integer chunkIndex,
            @RequestParam(required = false) Integer page
    ) {
        return ApiResponse.ok(documentService.listChunks(docId, chunkIndex, page));
    }
}
