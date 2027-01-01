package com.techmonitor.repository;

import com.techmonitor.domain.MonitoredProject;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;

public interface ProjectRepository extends JpaRepository<MonitoredProject, Long> {
    List<MonitoredProject> findAllByOrderByIdAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from MonitoredProject p where p.id = :id and p.active = true")
    Optional<MonitoredProject> lockActive(long id);
}
