package com.techmonitor.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import lombok.*;

@Entity
@Table(name = "report_logs")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReportLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id")
    private MonitoredProject project;

    @Column(nullable = false)
    private LocalDate reportDate;

    @Column(nullable = false)
    private int totalUpdatesFound;

    @Column(nullable = false)
    private int relevantRecommendations;

    @Column(nullable = false)
    private boolean emailSent;

    @Column(nullable = false, columnDefinition = "MEDIUMTEXT")
    private String htmlSnapshot;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void timestamp() {
        createdAt = Instant.now();
    }

    public void confirmDelivery() {
        emailSent = true;
    }
}
