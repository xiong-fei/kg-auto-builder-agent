package com.kgbuilder.web;

import com.kgbuilder.agent.AgentScopeProbeConfig;
import com.kgbuilder.common.ApiResponse;
import com.kgbuilder.config.KgProperties;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/health")
public class HealthController {

    private final JdbcTemplate jdbcTemplate;
    private final Driver neo4jDriver;
    private final KgProperties properties;
    private final AgentScopeProbeConfig.AgentScopeRuntimeFactory agentScopeFactory;

    public HealthController(
            JdbcTemplate jdbcTemplate,
            Driver neo4jDriver,
            KgProperties properties,
            AgentScopeProbeConfig.AgentScopeRuntimeFactory agentScopeFactory
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.neo4jDriver = neo4jDriver;
        this.properties = properties;
        this.agentScopeFactory = agentScopeFactory;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("service", "kg-auto-builder-backend");
        result.put("timestamp", OffsetDateTime.now().toString());
        result.put("postgres", checkPostgres());
        result.put("neo4j", checkNeo4j());
        result.put("agentScope", agentScopeFactory.probeSummary());
        return ApiResponse.ok(result);
    }

    private Map<String, Object> checkPostgres() {
        Map<String, Object> pg = new LinkedHashMap<>();
        try {
            Integer one = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            Boolean vectorInstalled = jdbcTemplate.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')",
                    Boolean.class
            );
            Integer tableCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name LIKE 'kg_%'",
                    Integer.class
            );
            pg.put("status", Integer.valueOf(1).equals(one) ? "UP" : "DOWN");
            pg.put("pgvectorEnabled", Boolean.TRUE.equals(vectorInstalled));
            pg.put("kgTableCount", tableCount);
        } catch (Exception ex) {
            pg.put("status", "DOWN");
            pg.put("error", ex.getMessage());
        }
        return pg;
    }

    private Map<String, Object> checkNeo4j() {
        Map<String, Object> neo = new LinkedHashMap<>();
        try (Session session = neo4jDriver.session(SessionConfig.forDatabase(properties.getNeo4j().getDatabase()))) {
            int val = session.run("RETURN 1 AS ok").single().get("ok").asInt();
            neo.put("status", val == 1 ? "UP" : "DOWN");
            neo.put("uri", properties.getNeo4j().getUri());
            neo.put("database", properties.getNeo4j().getDatabase());
        } catch (Exception ex) {
            neo.put("status", "DOWN");
            neo.put("error", ex.getMessage());
        }
        return neo;
    }
}
