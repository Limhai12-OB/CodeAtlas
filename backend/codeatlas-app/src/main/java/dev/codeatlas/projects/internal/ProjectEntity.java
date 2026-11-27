package dev.codeatlas.projects.internal;

import dev.codeatlas.projects.api.ProjectRef;
import dev.codeatlas.projects.api.SourceType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "projects")
class ProjectEntity {

    @Id
    private UUID id;

    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    @Column(nullable = false)
    private String name;

    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, updatable = false)
    private SourceType sourceType;

    @Column(name = "repository_url", updatable = false)
    private String repositoryUrl;

    @Column(name = "default_branch")
    private String defaultBranch;

    @Column(name = "local_path", updatable = false)
    private String localPath;

    @Column(name = "ai_external_consent", nullable = false)
    private boolean aiExternalConsent;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProjectEntity() {
    }

    ProjectEntity(UUID id, UUID ownerId, String name, String description, SourceType sourceType, String repositoryUrl,
            String defaultBranch, String localPath, Instant now) {
        this.id = id;
        this.ownerId = ownerId;
        this.name = name;
        this.description = description;
        this.sourceType = sourceType;
        this.repositoryUrl = repositoryUrl;
        this.defaultBranch = defaultBranch;
        this.localPath = localPath;
        this.createdAt = now;
        this.updatedAt = now;
    }

    ProjectRef toRef() {
        return new ProjectRef(id, ownerId, name, sourceType, repositoryUrl, defaultBranch, localPath);
    }

    void rename(String name, Instant now) {
        this.name = name;
        this.updatedAt = now;
    }

    void describe(String description, Instant now) {
        this.description = description;
        this.updatedAt = now;
    }

    void changeDefaultBranch(String branch, Instant now) {
        this.defaultBranch = branch;
        this.updatedAt = now;
    }

    UUID getId() {
        return id;
    }

    UUID getOwnerId() {
        return ownerId;
    }

    String getName() {
        return name;
    }

    String getDescription() {
        return description;
    }

    SourceType getSourceType() {
        return sourceType;
    }

    String getRepositoryUrl() {
        return repositoryUrl;
    }

    String getDefaultBranch() {
        return defaultBranch;
    }

    String getLocalPath() {
        return localPath;
    }

    Instant getCreatedAt() {
        return createdAt;
    }

    Instant getUpdatedAt() {
        return updatedAt;
    }

    public boolean isAiExternalConsent() {
        return aiExternalConsent;
    }

    public void setAiExternalConsent(boolean consent, Instant now) {
        if (consent != aiExternalConsent) {
            aiExternalConsent = consent;
            updatedAt = now;
        }
    }
}
