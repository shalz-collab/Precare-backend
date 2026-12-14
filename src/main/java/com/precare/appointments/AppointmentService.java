package com.precare.appointments;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.precare.appointments.Repos.AppointmentRepository;
import com.precare.appointments.Repos.HospitalRepository;
import com.precare.common.ApiException;
import com.precare.config.PreCareProperties;

@Service
public class AppointmentService {

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final DateTimeFormatter TIME_12H = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    private final HospitalRepository hospitals;
    private final AppointmentRepository appointments;
    private final ZoneId zone;

    public AppointmentService(HospitalRepository hospitals, AppointmentRepository appointments, PreCareProperties props) {
        this.hospitals = hospitals;
        this.appointments = appointments;
        this.zone = ZoneId.of(props.timezone());
    }

    /** A hospital with its distance from the caller and a turn-by-turn maps link. */
    public record NearbyHospital(Hospital hospital, double distanceKm, String mapsUrl, boolean closest) {
        public Map<String, Object> toMap() {
            Hospital h = hospital;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", h.getCode());
            m.put("name", h.getName());
            m.put("doctor_name", h.getDoctorName());
            m.put("specialization", h.getSpecialization());
            m.put("rating", h.getRating());
            m.put("user_ratings_total", h.getUserRatingsTotal());
            m.put("address", h.getAddress());
            m.put("lat", h.getLatitude());
            m.put("lon", h.getLongitude());
            m.put("phone", h.getPhone());
            m.put("website", h.getWebsite());
            m.put("aiRecommended", closest || h.isAiRecommended());
            m.put("availability", h.getAvailability());
            m.put("experience", h.getExperience());
            m.put("distance_km", distanceKm);
            m.put("mapsUrl", mapsUrl);
            if (closest) {
                m.put("isClosest", true);
                m.put("aiReason", "Closest verified maternity hospital to your current location (" + distanceKm + " km away).");
            }
            return m;
        }
    }

    /** Hospitals sorted by distance when a location is given; first entry is marked closest. */
    @Transactional(readOnly = true)
    public List<NearbyHospital> nearby(Double lat, Double lon) {
        boolean located = lat != null && lon != null;
        List<NearbyHospital> out = new ArrayList<>();
        for (Hospital h : hospitals.findByActiveTrueOrderByIdAsc()) {
            double d = located ? distanceKm(lat, lon, h.getLatitude(), h.getLongitude()) : 1.2;
            out.add(new NearbyHospital(h, d, mapsUrl(lat, lon, h.getLatitude(), h.getLongitude()), false));
        }
        if (located) {
            out.sort(Comparator.comparingDouble(NearbyHospital::distanceKm));
        }
        if (!out.isEmpty()) {
            NearbyHospital first = out.get(0);
            out.set(0, new NearbyHospital(first.hospital(), first.distanceKm(), first.mapsUrl(), true));
        }
        return out;
    }

    /** Creates an appointment with the nearest doctor (used by triage for WARNING reports). */
    @Transactional
    public Appointment scheduleNearest(Long userId, Long reportId, String patientName, boolean autoConfirm,
                                       String notes, Double lat, Double lon, Duration leadTime) {
        NearbyHospital nearest = nearby(lat, lon).stream().findFirst()
                .orElseThrow(() -> new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "No hospitals are configured"));
        Appointment a = new Appointment();
        a.setUserId(userId);
        a.setReportId(reportId);
        a.setHospitalId(nearest.hospital().getId());
        a.setPatientName(patientName);
        a.setDoctorName(nearest.hospital().getDoctorName());
        a.setHospitalName(nearest.hospital().getName());
        a.setAppointmentTime(Instant.now().plus(leadTime));
        a.setStatus(autoConfirm ? Appointment.CONFIRMED : Appointment.PENDING_CONFIRMATION);
        a.setNotes(notes);
        return appointments.save(a);
    }

    @Transactional
    public Appointment book(Long userId, String patientName, String doctorName, String hospitalName,
                            String preferredDate, String preferredTime) {
        LocalDate date = parseDate(preferredDate);
        LocalTime time = parseTime(preferredTime);
        Instant when = date.atTime(time).atZone(zone).toInstant();
        if (when.isBefore(Instant.now())) {
            throw ApiException.badRequest("Preferred date/time is in the past");
        }
        Hospital defaultHospital = hospitals.findByActiveTrueOrderByIdAsc().stream().findFirst().orElse(null);
        Appointment a = new Appointment();
        a.setUserId(userId);
        a.setPatientName(patientName);
        a.setDoctorName(notBlank(doctorName) ? doctorName.trim()
                : defaultHospital != null ? defaultHospital.getDoctorName() : "On-call obstetrician");
        a.setHospitalName(notBlank(hospitalName) ? hospitalName.trim()
                : defaultHospital != null ? defaultHospital.getName() : "Nearest maternity hospital");
        if (!notBlank(hospitalName) && defaultHospital != null) {
            a.setHospitalId(defaultHospital.getId());
        }
        a.setAppointmentTime(when);
        a.setStatus(Appointment.BOOKED);
        a.setNotes("Preferred date: " + date + ", Time: " + time.format(TIME_12H));
        return appointments.save(a);
    }

    @Transactional
    public Appointment cancel(Appointment a) {
        a.setStatus(Appointment.CANCELLED);
        return a;
    }

    public String formatLocalTime(Instant t) {
        return t.atZone(zone).toLocalTime().format(TIME_12H);
    }

    public String formatLocalDate(Instant t) {
        return t.atZone(zone).toLocalDate().toString();
    }

    private LocalDate parseDate(String s) {
        if (!notBlank(s)) {
            return LocalDate.now(zone).plusDays(1);
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("preferred_date must be YYYY-MM-DD");
        }
    }

    private static LocalTime parseTime(String s) {
        if (!notBlank(s)) {
            return LocalTime.of(10, 30);
        }
        String v = s.trim().toUpperCase(Locale.ENGLISH);
        try {
            if (v.endsWith("AM") || v.endsWith("PM")) {
                return LocalTime.parse(v.replaceAll("\\s*(AM|PM)$", " $1"),
                        DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH));
            }
            return LocalTime.parse(v);
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("preferred_time must look like '10:30 AM' or '14:30'");
        }
    }

    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLon / 2), 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return Math.round(EARTH_RADIUS_KM * c * 10.0) / 10.0;
    }

    static String mapsUrl(Double lat, Double lon, double destLat, double destLon) {
        String origin = lat != null && lon != null ? "origin=" + lat + "," + lon + "&" : "";
        return "https://www.google.com/maps/dir/?api=1&" + origin + "destination=" + destLat + "," + destLon
                + "&travelmode=driving";
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
