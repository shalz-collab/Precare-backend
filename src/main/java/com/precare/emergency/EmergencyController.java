package com.precare.emergency;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.precare.auth.AuthService;
import com.precare.auth.Repositories.UserRepository;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.reports.Report;
import com.precare.reports.ReportRepository;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/emergency")
@Tag(name = "Emergency")
public class EmergencyController {

    public record TriggerRequest(String userId, @Size(max = 500) String location, @Size(max = 32) String severity,
                                 Double lat, Double lon) {
    }

    private final EmergencyService service;
    private final EmergencyRepository emergencies;
    private final ReportRepository reports;
    private final UserRepository users;
    private final AuthService auth;

    public EmergencyController(EmergencyService service, EmergencyRepository emergencies, ReportRepository reports,
                               UserRepository users, AuthService auth) {
        this.service = service;
        this.emergencies = emergencies;
        this.reports = reports;
        this.users = users;
        this.auth = auth;
    }

    @PostMapping("/trigger")
    public Map<String, Object> trigger(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody TriggerRequest body) {
        User user = body.userId() == null || body.userId().isBlank()
                ? auth.getUser(me.id()) : auth.getByPublicId(body.userId());
        me.assertCanAccess(user.getId());
        String location = body.location();
        if ((location == null || location.isBlank()) && body.lat() != null && body.lon() != null) {
            location = body.lat() + "," + body.lon();
        }
        Report last = reports.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).orElse(null);
        Emergency e = service.trigger(user, last == null ? null : last.getId(), body.severity(), location,
                "Triggered manually from the app");
        return view(e);
    }

    @GetMapping("/active")
    public Map<String, Object> active(@AuthenticationPrincipal CurrentUser me) {
        return emergencies.findFirstByUserIdAndStatusOrderByTriggeredAtDesc(me.id(), Emergency.OPEN)
                .map(this::view)
                .orElseGet(() -> Map.of("status", "NONE", "message", "No active emergency"));
    }

    @GetMapping
    public List<Map<String, Object>> history(@AuthenticationPrincipal CurrentUser me) {
        return emergencies.findByUserIdOrderByTriggeredAtDesc(me.id()).stream().map(this::view).toList();
    }

    /** Dispatch board for responders and clinicians. */
    @GetMapping("/open")
    @PreAuthorize("hasAnyRole('DOCTOR','EMERGENCY','HEALTHCARE_STAFF','ADMIN')")
    public List<Map<String, Object>> open() {
        return emergencies.findByStatusOrderByTriggeredAtDesc(Emergency.OPEN).stream().map(this::view).toList();
    }

    @PostMapping("/{emergencyId}/resolve")
    @Transactional
    public Map<String, Object> resolve(@AuthenticationPrincipal CurrentUser me, @PathVariable String emergencyId) {
        Emergency e = emergencies.findByPublicId(emergencyId)
                .orElseThrow(() -> ApiException.notFound("Emergency not found"));
        me.assertCanAccess(e.getUserId());
        return view(service.resolve(e));
    }

    private Map<String, Object> view(Emergency e) {
        String userPublicId = users.findById(e.getUserId()).map(User::getPublicId).orElse(null);
        String reportPublicId = e.getReportId() == null ? null
                : reports.findById(e.getReportId()).map(Report::getPublicId).orElse(null);
        return EmergencyService.view(e, userPublicId, reportPublicId);
    }
}
