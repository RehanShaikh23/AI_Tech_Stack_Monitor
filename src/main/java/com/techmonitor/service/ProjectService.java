package com.techmonitor.service;

import com.techmonitor.domain.MonitoredProject;
import com.techmonitor.dto.Api.*;
import com.techmonitor.repository.ProjectRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NOT_FOUND;

@Service
@RequiredArgsConstructor
public class ProjectService {
    private final ProjectRepository projects;
    private final Clock clock;

    @Transactional
    public Project create(ProjectInput input) {
        return Project.of(projects.save(MonitoredProject.builder().name(input.name().trim())
                .githubOwner(input.githubOwner()).githubRepo(input.githubRepo()).defaultBranch(input.defaultBranch())
                .active(true).checkedHashes("").build()));
    }

    public List<Project> list() {
        return projects.findAllByOrderByIdAsc().stream().map(Project::of).toList();
    }

    public MonitoredProject get(long id) {
        return projects.findById(id).filter(MonitoredProject::isActive)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Active project not found"));
    }

    @Transactional
    public MonitoredProject lock(long id) {
        return projects.lockActive(id)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Active project not found"));
    }

    @Transactional
    public void checked(long id, Update update) {
        lock(id).checked(UpdateFilterService.hash(update), clock);
    }
}
