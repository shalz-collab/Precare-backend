package com.precare.appointments;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public final class Repos {

    private Repos() {
    }

    public interface HospitalRepository extends JpaRepository<Hospital, Long> {
        List<Hospital> findByActiveTrueOrderByIdAsc();
    }

    public interface AppointmentRepository extends JpaRepository<Appointment, Long> {
        Optional<Appointment> findByPublicId(String publicId);

        Optional<Appointment> findFirstByReportId(Long reportId);

        List<Appointment> findByUserIdOrderByAppointmentTimeDesc(Long userId);

        List<Appointment> findTop10ByUserIdAndStatusInOrderByAppointmentTimeAsc(Long userId, Collection<String> statuses);

        Optional<Appointment> findFirstByUserIdAndStatusInOrderByAppointmentTimeAsc(Long userId, Collection<String> statuses);
    }
}
