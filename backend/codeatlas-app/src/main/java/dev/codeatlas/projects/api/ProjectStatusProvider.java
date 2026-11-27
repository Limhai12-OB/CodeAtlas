package dev.codeatlas.projects.api;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Supplies analysis status for project views. Implemented by the analysis module, which depends on
 * projects (not the other way round), so this SPI keeps the module graph acyclic.
 */
public interface ProjectStatusProvider {

    Map<UUID, LatestAnalysis> latestFor(Collection<UUID> projectIds);
}
