package dev.codeatlas.analysis.api;

import java.util.UUID;

public record StartedAnalysis(UUID projectId, UUID snapshotId) {
}
