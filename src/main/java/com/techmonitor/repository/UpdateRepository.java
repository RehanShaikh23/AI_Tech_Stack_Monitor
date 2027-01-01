package com.techmonitor.repository;

import com.techmonitor.domain.DiscoveredUpdate;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface UpdateRepository extends JpaRepository<DiscoveredUpdate, Long> {
    @Query("select u.dedupHash from DiscoveredUpdate u where u.dedupHash in :hashes")
    Set<String> known(Collection<String> hashes);

    @Modifying
    @Query(value = """
        INSERT INTO discovered_updates
          (technology, release_version, update_type, source_url, release_notes, dedup_hash, published_at)
        VALUES (:tech, :version, :kind, :url, :notes, :hash, :published)
        ON DUPLICATE KEY UPDATE id = id
        """, nativeQuery = true)
    void ensureRelease(String tech, String version, String kind, String url, String notes,
                       String hash, java.time.Instant published);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DiscoveredUpdate> findByDedupHash(String hash);
}
