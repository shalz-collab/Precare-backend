package com.precare.emergency;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmergencyRepository extends JpaRepository<Emergency, Long> {

    Optional<Emergency> findByPublicId(String publicId);

    Optional<Emergency> findFirstByUserIdAndStatusOrderByTriggeredAtDesc(Long userId, String status);

    List<Emergency> findByUserIdOrderByTriggeredAtDesc(Long userId);

    List<Emergency> findByStatusOrderByTriggeredAtDesc(String status);
}
