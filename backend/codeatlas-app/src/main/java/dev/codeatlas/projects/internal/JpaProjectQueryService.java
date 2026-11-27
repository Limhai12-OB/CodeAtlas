package dev.codeatlas.projects.internal;

import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.projects.api.ProjectSummary;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class JpaProjectQueryService implements ProjectQueryService {

    private final ProjectRepository projects;

    JpaProjectQueryService(ProjectRepository projects) {
        this.projects = projects;
    }

    @Override
    public List<ProjectSummary> listForOwner(UUID ownerId) {
        return projects.findByOwnerIdOrderByUpdatedAtDesc(ownerId).stream()
                .map(p -> new ProjectSummary(p.getId(), p.getName(), p.getDescription(), p.getSourceType(),
                        p.getRepositoryUrl(), p.getDefaultBranch(), p.getCreatedAt(), p.getUpdatedAt()))
                .toList();
    }
}
