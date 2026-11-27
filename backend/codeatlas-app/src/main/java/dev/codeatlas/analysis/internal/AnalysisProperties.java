package dev.codeatlas.analysis.internal;

import dev.codeatlas.engine.inventory.InventoryConfig;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties(prefix = "codeatlas")
record AnalysisProperties(Worker worker, Inventory inventory) {

    /**
     * @param enabled           false runs the API-only role (no jobs are executed in this process)
     * @param staleAfter        a RUNNING job without heartbeat for this long is failed
     * @param jobTimeout        wall-clock limit per analysis
     */
    record Worker(boolean enabled, int concurrency, Duration pollInterval, Duration heartbeatInterval,
            Duration staleAfter, Duration jobTimeout) {
    }

    record Inventory(int maxFiles, DataSize maxSourceFileBytes) {
    }

    InventoryConfig inventoryConfig() {
        InventoryConfig defaults = InventoryConfig.defaults();
        return new InventoryConfig(inventory.maxFiles(), inventory.maxSourceFileBytes().toBytes(), defaults.maxDepth(),
                defaults.excludedDirNames());
    }
}
