package dev.codeatlas.projects.web;

import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.projects.api.ProjectSummary;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/projects")
class ProjectController {

    private final ProjectQueryService projects;

    ProjectController(ProjectQueryService projects) {
        this.projects = projects;
    }

    @GetMapping
    List<ProjectSummary> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return projects.listForOwner(user.id());
    }
}
