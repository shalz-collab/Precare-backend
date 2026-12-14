package com.precare.maya;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.precare.ai.AiChatRouter;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

@RestController
@RequestMapping("/maya")
@Tag(name = "Ask Maya")
public class MayaController {

    public record ChatRequest(@NotBlank String message) {
    }

    private final MayaService maya;
    private final AiChatRouter ai;

    public MayaController(MayaService maya, AiChatRouter ai) {
        this.maya = maya;
        this.ai = ai;
    }

    /** Which AI providers are configured, in order, and which are cooling down after errors/rate limits. */
    @GetMapping("/ai/status")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Object> aiStatus() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", ai.enabled());
        out.put("providers", ai.status());
        return out;
    }

    @PostMapping("/chat")
    public Map<String, Object> chat(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody ChatRequest body) {
        return toMap(maya.chat(me.id(), body.message()));
    }

    @GetMapping("/chat/history")
    public List<Map<String, Object>> history(@AuthenticationPrincipal CurrentUser me,
                                             @RequestParam(defaultValue = "30") int limit) {
        return maya.recent(me.id(), Math.min(Math.max(limit, 1), 100)).stream().map(MayaController::message).toList();
    }

    @GetMapping("/chat/history/grouped")
    public Map<String, Object> grouped(@AuthenticationPrincipal CurrentUser me,
                                       @RequestParam(defaultValue = "100") int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        maya.grouped(me.id(), Math.min(Math.max(limit, 1), 300))
                .forEach((k, v) -> out.put(k, v.stream().map(MayaController::message).toList()));
        return out;
    }

    static Map<String, Object> toMap(MayaService.ChatResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reply", r.reply());
        m.put("latest_risk", r.latestRisk());
        m.put("answered_by", r.answeredBy());
        return m;
    }

    static Map<String, Object> message(MayaMessage m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", m.getId());
        out.put("role", m.getRole());
        out.put("content", m.getContent());
        out.put("is_user", "user".equals(m.getRole()));
        out.put("created_at", m.getCreatedAt());
        return out;
    }
}
