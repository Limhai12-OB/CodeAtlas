package dev.codeatlas.analysis.web;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.StartedAnalysis;
import dev.codeatlas.identity.api.AuthenticatedUser;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Creating a ZIP project needs both modules: the project and its first analysis are created together. */
@RestController
class ProjectImportController {

    private final AnalysisService analyses;

    ProjectImportController(AnalysisService analyses) {
        this.analyses = analyses;
    }

    @PostMapping(path = "/api/v1/projects/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    StartedAnalysis importZip(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam("name") String name,
            @RequestParam(name = "description", required = false) String description,
            @RequestPart("archive") MultipartFile archive) throws IOException {
        try (InputStream in = archive.getInputStream()) {
            return analyses.importZip(user.id(), name, description, in, archive.getOriginalFilename());
        }
    }
}
