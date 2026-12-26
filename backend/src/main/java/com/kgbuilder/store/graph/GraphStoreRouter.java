package com.kgbuilder.store.graph;

import org.springframework.stereotype.Component;

@Component
public class GraphStoreRouter {

    private final Neo4jBoltGraphStore neo4jBoltGraphStore;
    private final TuGraphBoltGraphStore tuGraphBoltGraphStore;

    public GraphStoreRouter(Neo4jBoltGraphStore neo4jBoltGraphStore, TuGraphBoltGraphStore tuGraphBoltGraphStore) {
        this.neo4jBoltGraphStore = neo4jBoltGraphStore;
        this.tuGraphBoltGraphStore = tuGraphBoltGraphStore;
    }

    public GraphStore resolve(String storeType) {
        if ("TUGRAPH".equalsIgnoreCase(storeType)) {
            return tuGraphBoltGraphStore;
        }
        return neo4jBoltGraphStore;
    }
}
