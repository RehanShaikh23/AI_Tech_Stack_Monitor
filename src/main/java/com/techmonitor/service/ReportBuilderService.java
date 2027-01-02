package com.techmonitor.service;

import com.techmonitor.domain.*;
import com.techmonitor.dto.Api.*;
import com.techmonitor.repository.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ReportBuilderService {
    private final ProjectService projects;
    private final RecommendationRepository recommendations;
    private final ReportLogRepository logs;
    private final Clock clock;

    @Transactional
    public ReportBatch daily(long projectId) {
        // Serialise with recommendations for this project before reading the pending set.
        var project = projects.lock(projectId);
        var pending = recommendations.pending(projectId);
        var date = LocalDate.now(clock);
        int checked = project.checkedToday(clock);
        var report = render(project.getName(), date, checked, pending);
        var log = logs.save(ReportLog.builder().project(project).reportDate(date).totalUpdatesFound(checked)
                .relevantRecommendations(pending.size()).htmlSnapshot(report.htmlBody()).build());
        pending.forEach(row -> row.includeIn(log));
        return new ReportBatch(log.getId(), report);
    }

    @Transactional
    public void delivered(long projectId, long reportId) {
        projects.lock(projectId);
        var log = logs.findByIdAndProjectId(reportId, projectId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found"));
        if (log.getRelevantRecommendations() == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Empty report");
        log.confirmDelivery();
    }

    public Report render(String name, LocalDate date, int checked, List<Recommendation> rows) {
        return ReportEmail.render(name, date, checked, rows);
    }
}
