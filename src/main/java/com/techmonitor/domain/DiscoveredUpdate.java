package com.techmonitor.domain;

import jakarta.persistence.*;
import java.time.Instant;
import lombok.*;

@Entity
@Table(name = "discovered_updates")
@Getter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DiscoveredUpdate {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 180)
    private String technology;

    @Column(nullable = false, length = 100)
    private String releaseVersion;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(java.sql.Types.VARCHAR)
    @Column(nullable = false, length = 24)
    private UpdateType updateType;

    @Column(nullable = false, length = 2048)
    private String sourceUrl;

    @Column(nullable = false, columnDefinition = "MEDIUMTEXT")
    private String releaseNotes;

    @Column(nullable = false, length = 64)
    private String dedupHash;

    @Column(nullable = false)
    private Instant publishedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void timestamp() {
        createdAt = Instant.now();
    }
}
