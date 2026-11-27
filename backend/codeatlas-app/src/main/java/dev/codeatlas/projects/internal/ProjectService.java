package dev.codeatlas.projects.internal;

import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.LocalSourcePolicy;
import dev.codeatlas.projects.api.LatestAnalysis;
import dev.codeatlas.projects.api.ProjectCommandService;
import dev.codeatlas.projects.api.ProjectDeletedEvent;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.projects.api.ProjectRef;
import dev.codeatlas.projects.api.ProjectStatusProvider;
import dev.codeatlas.projects.api.ProjectSummary;
import dev.codeatlas.projects.api.SourceType;
import dev.codeatlas.shared.error.ApiException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Project lifecycle. Every operation is scoped by owner; a project owned by someone else is
 * indistinguishable from a missing one (404), so existence is never revealed.
 */
@Service
@Transactional
class ProjectService implements ProjectQueryService, ProjectCommandService {

    private final ProjectRepository projects;
    private final LocalSourcePolicy localPolicy;
    private final ObjectProvider<ProjectStatusProvider> statusProvider;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    ProjectService(ProjectRepository projects, LocalSourcePolicy localPolicy,
            ObjectProvider<ProjectStatusProvider> statusProvider, ApplicationEventPublisher events, Clock clock) {
        this.projects = projects;
        this.localPolicy = localPolicy;
        this.statusProvider = statusProvider;
        this.events = events;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- queries

    @Override
    @Transactional(readOnly = true)
    public List<ProjectSummary> listForOwner(UUID ownerId) {
        List<ProjectEntity> owned = projects.findByOwnerIdOrderByUpdatedAtDesc(ownerId);
        Map<UUID, LatestAnalysis> latest = latest(owned.stream().map(ProjectEntity::getId).toList());
        return owned.stream().map(p -> toSummary(p, latest.get(p.getId()))).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectSummary get(UUID ownerId, UUID projectId) {
        ProjectEntity p = owned(ownerId, projectId);
        return toSummary(p, latest(List.of(p.getId())).get(p.getId()));
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectRef requireOwned(UUID ownerId, UUID projectId) {
        return owned(ownerId, projectId).toRef();
    }

    // ---------------------------------------------------------------- commands

    @Override
    public ProjectRef create(UUID ownerId, CreateProject command) {
        String name = requireName(ownerId, command.name());
        SourceType type = command.sourceType();
        String repositoryUrl = null;
        String branch = null;
        String localPath = null;
        switch (type) {
            case GITHUB -> {
                repositoryUrl = GitHubRepositoryRef.parse(command.repositoryUrl()).canonicalUrl();
                branch = blankToNull(command.branch());
                if (branch != null) {
                    GitHubRepositoryRef.validateRef(branch);
                }
            }
            case LOCAL -> localPath = localPolicy.validate(command.localPath());
            case ZIP -> throw new ApiException(HttpStatus.BAD_REQUEST, "use-upload",
                    "ZIP projects are created by uploading an archive");
        }
        return save(new ProjectEntity(UUID.randomUUID(), ownerId, name, blankToNull(command.description()), type,
                repositoryUrl, branch, localPath, clock.instant()));
    }

    @Override
    public ProjectRef createZip(UUID ownerId, String name, String description) {
        return save(new ProjectEntity(UUID.randomUUID(), ownerId, requireName(ownerId, name), blankToNull(description),
                SourceType.ZIP, null, null, null, clock.instant()));
    }

    @Override
    public ProjectSummary update(UUID ownerId, UUID projectId, UpdateProject command) {
        ProjectEntity p = owned(ownerId, projectId);
        if (command.name() != null && !command.name().trim().equals(p.getName())) {
            p.rename(requireName(ownerId, command.name()), clock.instant());
        }
        if (command.description() != null) {
            p.describe(blankToNull(command.description()), clock.instant());
        }
        if (command.aiExternalConsent() != null) {
            p.setAiExternalConsent(command.aiExternalConsent(), clock.instant());
        }
        if (command.defaultBranch() != null) {
            if (p.getSourceType() != SourceType.GITHUB) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "branch-not-applicable",
                        "Only GitHub projects have a default branch");
            }
            String branch = blankToNull(command.defaultBranch());
            if (branch != null) {
                GitHubRepositoryRef.validateRef(branch);
            }
            p.changeDefaultBranch(branch, clock.instant());
        }
        try {
            projects.flush();
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
        return get(ownerId, projectId);
    }

    @Override
    public void delete(UUID ownerId, UUID projectId) {
        ProjectEntity p = owned(ownerId, projectId);
        projects.delete(p);
        projects.flush();
        events.publishEvent(new ProjectDeletedEvent(projectId));
    }

    // ---------------------------------------------------------------- helpers

    private ProjectRef save(ProjectEntity entity) {
        try {
            return projects.saveAndFlush(entity).toRef();
        } catch (DataIntegrityViolationException e) {
            throw nameTaken();
        }
    }

    private ProjectEntity owned(UUID ownerId, UUID projectId) {
        return projects.findByIdAndOwnerId(projectId, ownerId).orElseThrow(() -> ApiException.notFound("Project"));
    }

    private String requireName(UUID ownerId, String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-name", "Project name must be 1–100 characters");
        }
        if (projects.existsByOwnerIdAndName(ownerId, name)) {
            throw nameTaken();
        }
        return name;
    }

    private Map<UUID, LatestAnalysis> latest(List<UUID> ids) {
        ProjectStatusProvider provider = statusProvider.getIfAvailable();
        return provider == null || ids.isEmpty() ? Map.of() : provider.latestFor(ids);
    }

    private static ProjectSummary toSummary(ProjectEntity p, LatestAnalysis latest) {
        return new ProjectSummary(p.getId(), p.getName(), p.getDescription(), p.getSourceType(), p.getRepositoryUrl(),
                p.getDefaultBranch(), p.getLocalPath(), latest, p.isAiExternalConsent(), p.getCreatedAt(), p.getUpdatedAt());
    }

    private static ApiException nameTaken() {
        return new ApiException(HttpStatus.CONFLICT, "project-name-taken", "You already have a project with this name");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
