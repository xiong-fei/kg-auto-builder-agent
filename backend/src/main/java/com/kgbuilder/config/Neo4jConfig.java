package com.kgbuilder.config;

import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class Neo4jConfig {

    @Bean(destroyMethod = "close")
    public Driver neo4jDriver(KgProperties properties) {
        KgProperties.Neo4j cfg = properties.getNeo4j();
        return GraphDatabase.driver(
                cfg.getUri(),
                AuthTokens.basic(cfg.getUsername(), cfg.getPassword())
        );
    }
}
