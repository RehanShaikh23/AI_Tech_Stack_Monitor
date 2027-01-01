package com.techmonitor.repository;

import com.techmonitor.domain.Recommendation;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface RecommendationRepository extends JpaRepository<Recommendation, Long> {
    @Query("select r.filePath from Recommendation r where r.project.id = :id and r.release.dedupHash = :hash")
    Set<String> reviewedPaths(long id, String hash);

    Optional<Recommendation> findByProjectIdAndReleaseIdAndFilePath(long projectId, long releaseId, String filePath);

    @Query("""
        select r from Recommendation r join fetch r.release
        where r.project.id = :id and r.emailed = false order by r.id
        """)
    List<Recommendation> pending(long id);
}
