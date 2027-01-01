package com.techmonitor.domain;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.*;

@Entity
@Table(name = "recommendations")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Recommendation {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id")
    private MonitoredProject project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "update_id")
    private DiscoveredUpdate release;

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "report_id")
    private ReportLog report;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(java.sql.Types.VARCHAR)
    @Column(nullable = false, length = 16)
    private Priority priority;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(java.sql.Types.VARCHAR)
    @Column(nullable = false, length = 24)
    private RecommendationStatus status;

    @Column(nullable = false, length = 100)
    private String currentVersion;

    @Column(nullable = false, length = 100)
    private String recommendedVersion;

    @Column(nullable = false, length = 1024)
    private String filePath;

    @Column(nullable = false, length = 128)
    private String codeLocation;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String existingSnippet;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String suggestedSnippet;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reasonSummary;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String expectedBenefits;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String risksAndBreakingChanges;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String migrationSteps;

    @Column(nullable = false, name = "is_emailed")
    private boolean emailed;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void timestamp() {
        createdAt = Instant.now();
    }

    public void includeIn(ReportLog log) {
        report = log;
        emailed = true;
    }

    public void changeStatus(RecommendationStatus value) {
        status = value;
    }
}
