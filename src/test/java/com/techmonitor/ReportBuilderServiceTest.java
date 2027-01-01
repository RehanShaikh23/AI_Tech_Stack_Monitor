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
        assertThat(builder.render("Project", LocalDate.now(), 0, List.of()).shouldSendEmail()).isFalse();
    }
}
