package com.precare.health;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HealthMetricRepository extends JpaRepository<HealthMetric, Long> {

    Optional<HealthMetric> findFirstByUserIdOrderByCreatedAtDesc(Long userId);

    List<HealthMetric> findByUserIdOrderByCreatedAtDesc(Long userId, Pageable page);
}
