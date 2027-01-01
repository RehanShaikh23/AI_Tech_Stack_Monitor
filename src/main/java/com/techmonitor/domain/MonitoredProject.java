package com.techmonitor.domain;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.*;

@Entity
@Table(name = "monitored_projects")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonitoredProject {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 39)
    private String githubOwner;

    @Column(nullable = false, length = 100)
    private String githubRepo;

    @Column(nullable = false, length = 200)
    private String defaultBranch;

    @Column(nullable = false, name = "is_active")
    private boolean active;

    private Instant lastScannedAt;

    @Column(nullable = false, columnDefinition = "MEDIUMTEXT")
    private String checkedHashes;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void timestamp() {
        createdAt = Instant.now();
    }

    public void checked(String hash, java.time.Clock clock) {
        String key = hash + "\n";
        if (lastScannedAt == null || !lastScannedAt.atZone(clock.getZone()).toLocalDate()
                .equals(java.time.LocalDate.now(clock))) checkedHashes = "";
        if (!checkedHashes.contains(key)) checkedHashes += key;
        lastScannedAt = clock.instant();
    }

    public int checkedToday(java.time.Clock clock) {
        if (lastScannedAt == null || !lastScannedAt.atZone(clock.getZone()).toLocalDate()
                .equals(java.time.LocalDate.now(clock))) return 0;
        return Math.toIntExact(checkedHashes.lines().count());
    }
}
