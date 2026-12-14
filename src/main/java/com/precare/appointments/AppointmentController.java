package com.precare.appointments;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.precare.appointments.Repos.AppointmentRepository;
import com.precare.auth.AuthService;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/appointments")
@Tag(name = "Appointments")
public class AppointmentController {

    public record BookRequest(String userId, @Size(max = 10) String preferredDate, @Size(max = 200) String doctorName,
                              @Size(max = 200) String hospitalName, @Size(max = 16) String preferredTime) {
    }

    public record AutoBookRequest(String userId, @Size(max = 200) String location, Double lat, Double lon) {
    }

    private final AppointmentService service;
    private final AppointmentRepository appointments;
    private final AuthService auth;

    public AppointmentController(AppointmentService service, AppointmentRepository appointments, AuthService auth) {
        this.service = service;
        this.appointments = appointments;
        this.auth = auth;
    }

    /** Public: lets the app show nearby hospitals before sign-in. */
    @GetMapping("/nearby-hospitals")
    public List<Map<String, Object>> nearbyHospitals(@RequestParam(required = false) Double lat,
                                                     @RequestParam(required = false) Double lon) {
        return service.nearby(lat, lon).stream().map(AppointmentService.NearbyHospital::toMap).toList();
    }

    @GetMapping
    public List<Map<String, Object>> mine(@AuthenticationPrincipal CurrentUser me) {
        return appointments.findByUserIdOrderByAppointmentTimeDesc(me.id()).stream().map(this::view).toList();
    }

    @PostMapping("/book")
    public Map<String, Object> book(@AuthenticationPrincipal CurrentUser me, @RequestBody BookRequest body) {
        User user = resolveTarget(me, body.userId());
        Appointment a = service.book(user.getId(), user.getFullName(), body.doctorName(), body.hospitalName(),
                body.preferredDate(), body.preferredTime());
        Map<String, Object> out = view(a);
        out.put("status", "booked");
        return out;
    }

    @PostMapping("/auto-book")
    public Map<String, Object> autoBook(@AuthenticationPrincipal CurrentUser me, @RequestBody AutoBookRequest body) {
        User user = resolveTarget(me, body.userId());
        String location = body.location() == null || body.location().isBlank() ? "Current Location" : body.location();
        Appointment a = service.scheduleNearest(user.getId(), null, user.getFullName(), true,
                "Auto-booked near " + location, body.lat(), body.lon(), Duration.ofHours(2));
        var nearest = service.nearby(body.lat(), body.lon()).get(0);
        Map<String, Object> out = view(a);
        out.put("status", "scheduled");
        out.put("time", "Within 2 hours");
        out.put("distance_km", nearest.distanceKm());
        out.put("mapsUrl", nearest.mapsUrl());
        return out;
    }

    @PostMapping("/{appointmentId}/confirm")
    @Transactional
    public Map<String, Object> confirm(@AuthenticationPrincipal CurrentUser me, @PathVariable String appointmentId) {
        Appointment a = load(me, appointmentId);
        if (Appointment.CANCELLED.equals(a.getStatus())) {
            throw ApiException.conflict("Appointment was cancelled");
        }
        a.setStatus(Appointment.CONFIRMED);
        return view(a);
    }

    @PostMapping("/{appointmentId}/cancel")
    @Transactional
    public Map<String, Object> cancel(@AuthenticationPrincipal CurrentUser me, @PathVariable String appointmentId) {
        return view(service.cancel(load(me, appointmentId)));
    }

    private Appointment load(CurrentUser me, String publicId) {
        Appointment a = appointments.findByPublicId(publicId)
                .orElseThrow(() -> ApiException.notFound("Appointment not found"));
        me.assertCanAccess(a.getUserId());
        return a;
    }

    private User resolveTarget(CurrentUser me, String userPublicId) {
        if (userPublicId == null || userPublicId.isBlank() || userPublicId.equals(me.publicId())) {
            return auth.getUser(me.id());
        }
        User target = auth.getByPublicId(userPublicId);
        me.assertCanAccess(target.getId());
        return target;
    }

    /** Snake_case view; includes the short aliases (doctor, hospital, time, date) older clients read. */
    Map<String, Object> view(Appointment a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getPublicId());
        m.put("appointment_id", a.getPublicId());
        m.put("patient_name", a.getPatientName());
        m.put("doctor_name", a.getDoctorName());
        m.put("doctor", a.getDoctorName());
        m.put("hospital_name", a.getHospitalName());
        m.put("hospital", a.getHospitalName());
        m.put("appointment_time", a.getAppointmentTime());
        m.put("date", service.formatLocalDate(a.getAppointmentTime()));
        m.put("time", service.formatLocalTime(a.getAppointmentTime()));
        m.put("status", a.getStatus());
        m.put("notes", a.getNotes());
        m.put("created_at", a.getCreatedAt());
        return m;
    }
}
