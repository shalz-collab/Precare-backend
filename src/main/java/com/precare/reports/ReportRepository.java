package com.precare.reports;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReportRepository extends JpaRepository<Report, Long> {

    Optional<Report> findByPublicId(String publicId);

    List<Report> findByUserIdOrderByCreatedAtDesc(Long userId);

    Optional<Report> findFirstByUserIdOrderByCreatedAtDesc(Long userId);

    List<Report> findAllByOrderByCreatedAtDesc(Pageable page);

    long countByUserId(Long userId);

    long countByUserIdAndRiskLevel(Long userId, String riskLevel);
}
