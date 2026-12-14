package com.precare.health;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.precare.common.ApiException;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/health-tracking")
@Tag(name = "Health Tracking")
public class HealthTrackingController {

    /** Plausibility bounds reject typos (e.g. 1200 mmHg) without judging clinical normality. */
    public record MetricsRequest(
            @NotNull @DecimalMin("2.0") @DecimalMax("25.0") Double hemoglobin,
            @NotNull @Min(50) @Max(260) Integer systolicBp,
            @NotNull @Min(30) @Max(180) Integer diastolicBp,
            @NotNull @DecimalMin("20") @DecimalMax("700") Double bloodGlucose,
            @NotNull @DecimalMin("25") @DecimalMax("250") Double weightKg) {
    }

    private final HealthMetricRepository metrics;

    public HealthTrackingController(HealthMetricRepository metrics) {
        this.metrics = metrics;
    }

    @PostMapping("/metrics")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> record(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody MetricsRequest body) {
        HealthMetric m = metrics.save(new HealthMetric(me.id(), body.hemoglobin(), body.systolicBp(), body.diastolicBp(),
                body.bloodGlucose(), body.weightKg()));
        return view(m);
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@AuthenticationPrincipal CurrentUser me) {
        return metrics.findFirstByUserIdOrderByCreatedAtDesc(me.id()).map(HealthTrackingController::view)
                .orElseThrow(() -> ApiException.notFound("No health metrics found"));
    }

    @GetMapping("/history")
    public List<Map<String, Object>> history(@AuthenticationPrincipal CurrentUser me,
                                             @RequestParam(defaultValue = "30") int limit) {
        return metrics.findByUserIdOrderByCreatedAtDesc(me.id(), PageRequest.of(0, Math.min(Math.max(limit, 1), 365)))
                .stream().map(HealthTrackingController::view).toList();
    }

    /** Cards for display plus the raw values and per-metric status for clients that chart them. */
    static Map<String, Object> view(HealthMetric m) {
        String hbStatus = hemoglobinStatus(m.getHemoglobin());
        String bpStatus = bloodPressureStatus(m.getSystolicBp(), m.getDiastolicBp());
        String gluStatus = glucoseStatus(m.getBloodGlucose());
        String wtStatus = weightStatus(m.getWeightKg());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.getId());
        out.put("cards", List.of(
                card("Hemoglobin", String.format(Locale.ROOT, "%.1f g/dL", m.getHemoglobin()), hbStatus),
                card("Blood Pressure", m.getSystolicBp() + "/" + m.getDiastolicBp() + " mmHg", bpStatus),
                card("Blood Glucose", String.format(Locale.ROOT, "%.0f mg/dL", m.getBloodGlucose()), gluStatus),
                card("Weight", String.format(Locale.ROOT, "%.1f kg", m.getWeightKg()), wtStatus)));
        out.put("hemoglobin", m.getHemoglobin());
        out.put("hemoglobin_status", hbStatus);
        out.put("systolic_bp", m.getSystolicBp());
        out.put("diastolic_bp", m.getDiastolicBp());
        out.put("blood_pressure_status", bpStatus);
        out.put("blood_glucose", m.getBloodGlucose());
        out.put("blood_glucose_status", gluStatus);
        out.put("weight_kg", m.getWeightKg());
        out.put("weight_kg_status", wtStatus);
        out.put("captured_at", m.getCreatedAt());
        return out;
    }

    private static Map<String, Object> card(String title, String value, String status) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("title", title);
        c.put("value", value);
        c.put("status", status);
        return c;
    }

    // Same thresholds as the original health_tracking_service.py
    static String hemoglobinStatus(double v) {
        return v < 11.0 ? "Low" : v > 15.0 ? "High" : "Normal";
    }

    static String bloodPressureStatus(int sys, int dia) {
        if (sys >= 140 || dia >= 90) {
            return "High";
        }
        return sys < 90 || dia < 60 ? "Low" : "Normal";
    }

    static String glucoseStatus(double v) {
        return v >= 140 ? "High" : v < 70 ? "Low" : "Normal";
    }

    static String weightStatus(double v) {
        return v < 45 ? "Low" : v > 95 ? "High" : "Normal";
    }
}
