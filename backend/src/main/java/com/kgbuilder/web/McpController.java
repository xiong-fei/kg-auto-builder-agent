package com.kgbuilder.web;

import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.common.BizException;
import com.kgbuilder.mcp.McpToolService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mcp")
public class McpController {

    private final McpToolService mcpToolService;

    public McpController(McpToolService mcpToolService) {
        this.mcpToolService = mcpToolService;
    }

    @GetMapping("/tools")
    public ApiResponse<Map<String, Object>> listTools() {
        List<Map<String, Object>> tools = mcpToolService.listTools();
        return ApiResponse.ok(Map.of("protocol", "MCP-1.0", "tools", tools));
    }

    @SuppressWarnings("unchecked")
    @PostMapping("/call")
    public ApiResponse<Map<String, Object>> callTool(@RequestBody Map<String, Object> req) {
        String name = req.get("name") == null ? "" : String.valueOf(req.get("name")).trim();
        if (name.isBlank()) {
            throw BizException.badRequest("MCP 调用缺少工具名 name");
        }
        Map<String, Object> args = req.get("arguments") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        return ApiResponse.ok(mcpToolService.callTool(name, args));
    }
}
