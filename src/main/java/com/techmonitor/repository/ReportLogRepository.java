package com.techmonitor.repository;

import com.techmonitor.domain.ReportLog;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface ReportLogRepository extends JpaRepository<ReportLog, Long> {
    Optional<ReportLog> findByIdAndProjectId(long id, long projectId);
}
