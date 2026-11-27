package dev.codeatlas.projects.web;

import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.projects.api.ProjectCommandService;
import dev.codeatlas.projects.api.ProjectCommandService.CreateProject;
import dev.codeatlas.projects.api.ProjectCommandService.UpdateProject;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.projects.api.ProjectSummary;
import dev.codeatlas.projects.api.SourceType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects")
class ProjectController {

    private final ProjectQueryService queries;
    private final ProjectCommandService commands;

    ProjectController(ProjectQueryService queries, ProjectCommandService commands) {
        this.queries = queries;
        this.commands = commands;
    }

    /** GITHUB: {@code repositoryUrl} (+ optional {@code branch}). LOCAL: {@code localPath}. ZIP: use the upload endpoint. */
    record CreateProjectRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 2000) String description,
            @NotNull SourceType sourceType,
            @Size(max = 300) String repositoryUrl,
            @Size(max = 200) String branch,
            @Size(max = 1024) String localPath) {
    }

    record UpdateProjectRequest(
            @Size(min = 1, max = 100) String name,
            @Size(max = 2000) String description,
            @Size(max = 200) String defaultBranch,
            Boolean aiExternalConsent) {
    }

    @GetMapping
    List<ProjectSummary> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return queries.listForOwner(user.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ProjectSummary create(@AuthenticationPrincipal AuthenticatedUser user, @Valid @RequestBody CreateProjectRequest req) {
        var ref = commands.create(user.id(), new CreateProject(req.name(), req.description(), req.sourceType(),
                req.repositoryUrl(), req.branch(), req.localPath()));
        return queries.get(user.id(), ref.id());
    }

    @GetMapping("/{projectId}")
    ProjectSummary get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
        return queries.get(user.id(), projectId);
    }

    @PatchMapping("/{projectId}")
    ProjectSummary update(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId,
            @Valid @RequestBody UpdateProjectRequest req) {
        return commands.update(user.id(), projectId, new UpdateProject(req.name(), req.description(), req.defaultBranch(),
                req.aiExternalConsent()));
    }

    @DeleteMapping("/{projectId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID projectId) {
        commands.delete(user.id(), projectId);
    }
}
