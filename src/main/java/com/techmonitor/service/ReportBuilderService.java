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
import org.springframework.web.util.HtmlUtils;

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
        String subject = name + " | Stack review | " + date + " (" + rows.size() + ")";
        if (rows.isEmpty()) return new Report(false, subject, "", 0);
        var sorted = rows.stream().sorted(Comparator.comparing(Recommendation::getPriority)).toList();
        long urgent = rows.stream().filter(r -> r.getPriority().compareTo(Priority.HIGH) <= 0).count();
        String first = escape(sorted.getFirst().getRelease().getTechnology());
        String summary = urgent == 0 ? "No high or critical items were found. "
                : "Review the " + urgent + " high or critical " + (urgent == 1 ? "item" : "items") + " today. ";
        summary += "Start with " + first + " and test the proposed change before deploying.";
        StringBuilder html = new StringBuilder("""
            <!doctype html><html lang="en"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <meta name="color-scheme" content="light dark"></head>
            <body style="margin:0;background:#edf1f6;color:#1b2739;font:15px/1.55 Arial,sans-serif">
            <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"><tr><td align="center">
            <table role="presentation" width="100%%" cellpadding="0" cellspacing="0"
                   style="max-width:660px;table-layout:fixed;text-align:left;overflow-wrap:anywhere">
            <tr><td style="padding:24px;background:#152d42;color:#ffffff">
            <div style="font-size:12px;letter-spacing:2px;color:#95e2d3">DAILY STACK REVIEW</div>
            <h1 style="font-size:24px;margin:8px 0">%s</h1>%s &nbsp;·&nbsp; %d updates checked &nbsp;·&nbsp; %d actionable
            </td></tr><tr><td style="padding:20px;background:#ffffff;color:#1b2739">%s</td></tr>
            """.formatted(escape(name), date, checked, rows.size(), summary));
        for (var row : sorted) card(html, row);
        html.append("</table></td></tr></table></body></html>");
        return new Report(true, subject, html.toString(), rows.size());
    }

    private void card(StringBuilder html, Recommendation row) {
        String color = switch (row.getPriority()) {
            case CRITICAL -> "#b91c1c";
            case HIGH -> "#984c00";
            case MEDIUM -> "#1756ae";
            case LOW -> "#475569";
        };
        html.append("<tr><td style='height:12px'></td></tr><tr><td style='background:#ffffff;color:#172638;padding:20px'>")
                .append("<span style='font-size:12px;font-weight:bold;padding:5px 9px;color:#ffffff;background:")
                .append(color).append("'>").append(row.getPriority()).append("</span>")
                .append("<h2 style='font-size:19px;margin:12px 0 4px'>").append(escape(row.getRelease().getTechnology()))
                .append(" &nbsp;").append(escape(row.getCurrentVersion())).append(" &rarr; ")
                .append(escape(row.getRecommendedVersion())).append("</h2><code style='word-break:break-all'>")
                .append(escape(row.getFilePath())).append(" · ").append(escape(row.getCodeLocation())).append("</code>")
                .append("<p>").append(escape(row.getReasonSummary()).replace("\n", "<br>")).append("</p>")
                .append("<strong>Expected benefit</strong><br>").append(escape(row.getExpectedBenefits()))
                .append(code("Current", row.getExistingSnippet())).append(code("Proposed for review", row.getSuggestedSnippet()))
                .append("<strong>Risks and breaking changes</strong><br>").append(escape(row.getRisksAndBreakingChanges()))
                .append("<p><strong>Migration steps</strong></p><ol style='padding-left:22px'>");
        row.getMigrationSteps().lines().forEach(step -> html.append("<li>").append(escape(step)).append("</li>"));
        html.append("</ol><a style='color:#1756ae' href=\"").append(escape(row.getRelease().getSourceUrl()))
                .append("\">Read the official source &rarr;</a></td></tr>");
    }

    private String code(String label, String text) {
        return "<p style='margin-bottom:4px'><strong>" + label + "</strong></p>"
                + "<pre style='margin-top:0;white-space:pre-wrap;word-break:break-all;background:#14283a;color:#ecf5fa;padding:12px'>"
                + "<code>" + escape(text) + "</code></pre>";
    }

    private String escape(String text) {
        return HtmlUtils.htmlEscape(text, "UTF-8");
    }
}
