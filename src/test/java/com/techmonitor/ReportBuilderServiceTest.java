package com.techmonitor;

import com.techmonitor.domain.*;
import com.techmonitor.service.ReportBuilderService;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReportBuilderServiceTest {
    private final ReportBuilderService builder = new ReportBuilderService(null, null, null, Clock.systemUTC());

    private Recommendation item(Priority priority) {
        return Recommendation.builder().priority(priority)
                .release(DiscoveredUpdate.builder().technology("T&A").sourceUrl("https://example.org/?a=b&c=d").build())
                .currentVersion("1").recommendedVersion("2").filePath("a<b").codeLocation("L12")
                .existingSnippet("<script>alert(1)</script>").suggestedSnippet("<xml>").reasonSummary("a&b")
                .expectedBenefits("Check performance").risksAndBreakingChanges("Review defaults")
                .migrationSteps("Build\nTest").build();
    }

    @Test void escapesAndSortsAllFourPriorities() {
        var report = builder.render("Sample<project>", LocalDate.of(2026, 1, 15), 10,
                List.of(item(Priority.LOW), item(Priority.CRITICAL), item(Priority.MEDIUM), item(Priority.HIGH)));
        assertThat(report.shouldSendEmail()).isTrue();
        assertThat(report.relevantCount()).isEqualTo(4);
        assertThat(report.htmlBody()).containsSubsequence("CRITICAL", "HIGH", "MEDIUM", "LOW")
                .contains("10 updates checked", "Sample&lt;project&gt;", "&lt;script&gt;", "&lt;xml&gt;",
                        "a=b&amp;c=d", "<li>Build</li><li>Test</li>").doesNotContain("<script>");
    }

    @Test void noEmailForEmptyBatch() {
        var report = builder.render("Project", LocalDate.of(2027, 1, 2), 9, List.of());
        assertThat(report.shouldSendEmail()).isFalse();
        assertThat(report.relevantCount()).isZero();
        assertThat(report.htmlBody()).contains("Daily stack review", "2 Jan 2027", "9 updates checked",
                "No new recommendations.", "<!--scan-warnings-->", "<!--analysis-details-->")
                .doesNotContain("AI recommendation", "Migration steps", "{{");
    }

    @Test void linksToTheReviewedCommitAndPreservesLiteralTemplateSyntaxInEvidence() {
        String sha = "a123456789".repeat(4);
        var row = Recommendation.builder().priority(Priority.HIGH)
                .release(DiscoveredUpdate.builder().technology("spring boot").sourceUrl("https://example.org").build())
                .project(MonitoredProject.builder().githubOwner("team").githubRepo("app").build())
                .filePath("my app/pom #1.xml").codeLocation("L8 @ " + sha)
                .currentVersion("3.5.16").recommendedVersion("4.2.1")
                .existingSnippet("<tag>{{source}} $1</tag>").suggestedSnippet("<tag>new</tag>")
                .reasonSummary("AI recommendation — Run the integration checks.\nRelease note excerpt — <img onerror=x> "
                        + "[#42](https://github.com/org/app/issues/42) [#33](https://github.com/org/app/issues/32)")
                .expectedBenefits("Check performance").risksAndBreakingChanges("Review defaults")
                .migrationSteps("Build\nTest").build();
        var report = builder.render("Project", LocalDate.of(2027, 1, 2), 1, List.of(row));
        assertThat(report.subject()).isEqualTo("Project | Stack review | 2027-01-02 (1)");
        assertThat(report.htmlBody()).contains("https://github.com/team/app/blob/" + sha + "/my%20app/pom%20%231.xml#L8",
                        "1 update checked", "Spring Boot", "AI recommendation", "Run the integration checks.",
                        "&lt;img onerror=x&gt;", "&lt;tag&gt;{{source}} $1&lt;/tag&gt;", "L8 @ " + sha)
                .contains("href=\"https://github.com/org/app/issues/42\">#42</a>")
                .doesNotContain("<img onerror", "Review note", "href=\"https://github.com/org/app/issues/32\"");
    }
}
