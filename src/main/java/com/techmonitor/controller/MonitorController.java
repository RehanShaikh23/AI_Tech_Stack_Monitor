package com.techmonitor.controller;

import com.techmonitor.dto.Api.*;
import com.techmonitor.service.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MonitorController {
    private final ProjectService projects;
    private final UpdateFilterService updates;
    private final ContextPreparationService contexts;
    private final RecommendationService recommendations;
    private final ReportBuilderService reports;

    @PostMapping("/projects")
    @ResponseStatus(HttpStatus.CREATED)
    Project register(@RequestBody @Valid ProjectInput input) {
        return projects.create(input);
    }

    @GetMapping("/projects")
    List<Project> list() {
        return projects.list();
    }

    @PostMapping("/updates/filter-new")
    List<Update> filter(@RequestBody @Size(max = 100) List<@NotNull @Valid Update> batch) {
        return updates.unseen(batch);
    }

    @GetMapping("/projects/{projectId}/inventory")
    List<Map<String, Object>> inventory(@PathVariable @Positive long projectId) {
        return contexts.inventory(projectId);
    }

    @PostMapping("/projects/{projectId}/prepare-context")
    Context prepare(@PathVariable @Positive long projectId, @RequestBody @Valid Update update) {
        return contexts.prepare(projectId, update);
    }

    @PostMapping("/projects/{projectId}/recommendations")
    Result save(@PathVariable @Positive long projectId, @RequestBody @Valid Submission submission) {
        return recommendations.save(projectId, submission);
    }

    @GetMapping("/projects/{projectId}/daily-report")
    ResponseEntity<Report> report(@PathVariable @Positive long projectId, HttpServletRequest request) {
        if (!request.getMethod().equals("GET"))
            throw new ResponseStatusException(HttpStatus.METHOD_NOT_ALLOWED, "Report requires GET");
        var batch = reports.daily(projectId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Report-Id", Long.toString(batch.id())).body(batch.report());
    }

    @PostMapping("/projects/{projectId}/reports/{reportId}/delivered")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delivered(@PathVariable @Positive long projectId, @PathVariable @Positive long reportId) {
        reports.delivered(projectId, reportId);
    }

    @PatchMapping("/recommendations/{id}/status")
    Result change(@PathVariable @Positive long id, @Valid @RequestBody StatusChange change) {
        return recommendations.change(id, change);
    }
}
