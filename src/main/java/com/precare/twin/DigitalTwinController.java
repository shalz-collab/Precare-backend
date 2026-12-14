package com.precare.twin;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.precare.auth.AuthService;
import com.precare.auth.User;
import com.precare.common.ApiException;
import com.precare.common.Json;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * "Digital twin": a rule-based projection from BP history and hemoglobin (same rules as the
 * original backend; no predictive model yet).
 */
@RestController
@RequestMapping("/twin")
@Tag(name = "Digital Twin")
public class DigitalTwinController {

    public interface DigitalTwinRepository extends JpaRepository<DigitalTwin, Long> {
        Optional<DigitalTwin> findFirstByUserIdOrderByCreatedAtDesc(Long userId);
    }

    public record TwinCreateRequest(String userId, @NotNull @Min(12) @Max(60) Integer age,
                                    @NotNull @Size(max = 50) List<String> bpHistory,
                                    @NotNull Double hemoglobin, @NotNull Boolean diabetes) {
    }

    private static final Pattern BP = Pattern.compile("(\\d{2,3})\\s*/\\s*(\\d{2,3})");

    private final DigitalTwinRepository twins;
    private final AuthService auth;

    public DigitalTwinController(DigitalTwinRepository twins, AuthService auth) {
        this.twins = twins;
        this.auth = auth;
    }

    @PostMapping("/create")
    public Map<String, Object> create(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody TwinCreateRequest body) {
        User user = body.userId() == null || body.userId().isBlank()
                ? auth.getUser(me.id()) : auth.getByPublicId(body.userId());
        me.assertCanAccess(user.getId());

        // Original rule matched the strings "160/", "170/", "180/"; generalised to systolic >= 160.
        boolean highBp = body.bpHistory().stream().anyMatch(bp -> {
            Matcher m = BP.matcher(bp);
            return m.find() && Integer.parseInt(m.group(1)) >= 160;
        });
        String prediction;
        String alert;
        if (highBp || body.hemoglobin() < 10) {
            prediction = "High chance of preeclampsia";
            alert = "BP likely to worsen in 7 days";
        } else {
            prediction = "Moderate risk profile";
            alert = "Continue regular monitoring over next 7 days";
        }
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("age", body.age());
        state.put("bp_history", body.bpHistory());
        state.put("hemoglobin", body.hemoglobin());
        state.put("diabetes", body.diabetes());
        DigitalTwin twin = twins.save(new DigitalTwin(user.getId(), Json.write(state), prediction, alert));
        return view(twin);
    }

    @GetMapping("/latest/{userId}")
    public Map<String, Object> latest(@AuthenticationPrincipal CurrentUser me, @PathVariable String userId) {
        User user = auth.getByPublicId(userId);
        me.assertCanAccess(user.getId());
        return twins.findFirstByUserIdOrderByCreatedAtDesc(user.getId()).map(this::view)
                .orElseThrow(() -> ApiException.notFound("No digital twin yet"));
    }

    private Map<String, Object> view(DigitalTwin t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("twin_id", t.getPublicId());
        m.put("risk_prediction", t.getRiskPrediction());
        m.put("future_alert", t.getFutureAlert());
        m.put("model_state", Json.readMap(t.getModelState()));
        m.put("created_at", t.getCreatedAt());
        return m;
    }
}
