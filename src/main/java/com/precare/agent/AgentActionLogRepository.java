package com.precare.agent;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.precare.common.Json;

public interface AgentActionLogRepository extends JpaRepository<AgentActionLog, Long> {

    List<AgentActionLog> findByReportIdOrderByCreatedAtAsc(Long reportId);

    default void log(Long reportId, String phase, String decision, Object details) {
        save(new AgentActionLog(reportId, phase, decision, Json.write(details)));
    }
}
