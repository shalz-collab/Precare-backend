package com.precare.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import com.precare.auth.GoogleIdTokenVerifier;
import com.precare.common.ApiException;
import com.precare.notify.NotificationService;
import com.precare.reports.ReportService;

import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end over real HTTP against the full application (H2 in PostgreSQL mode, Flyway schema,
 * security, JSON conventions), the way an iOS or Android client would call it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:precare-it;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
        "precare.storage.local-dir=target/test-uploads",
        "precare.ocr.tesseract-command=",
        "precare.ai.enabled=false",
})
class ApiFlowIntegrationTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DANGER_REPORT = """
            Antenatal Checkup Report
            Patient Name: Mrs. Meena Kumar
            Age: 31 years
            Gestational Age: 34 weeks
            BP: 152/102 mmHg
            Urine protein: ++
            Fetal heart rate 120 bpm
            """;
    private static final String WARNING_REPORT = """
            Prenatal visit
            Gestational age: 26 weeks
            Blood pressure 134/86 mmHg
            Hb 10.6 g/dl
            """;

    @LocalServerPort
    int port;

    @MockitoSpyBean
    NotificationService notifications;

    @MockitoSpyBean // a spy, so the real bean is still created by Spring
    GoogleIdTokenVerifier google;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, Map<String, Object> body, List<Object> list, String raw) {
        @SuppressWarnings("unchecked")
        Map<String, Object> map(String key) {
            return (Map<String, Object>) body.get(key);
        }
    }

    // --------------------------------------------------------------------------- tests

    @Test
    void publicEndpointsAndApiDocs() throws Exception {
        assertThat(get("/health", null).body()).containsEntry("status", "ok");
        Res docs = get("/openapi.json", null);
        assertThat(docs.status()).isEqualTo(200);
        assertThat(docs.raw()).contains("/reports/upload").contains("/auth/login");

        Res hospitals = get("/appointments/nearby-hospitals?lat=13.06&lon=80.25", null);
        assertThat(hospitals.status()).isEqualTo(200);
        @SuppressWarnings("unchecked")
        Map<String, Object> closest = (Map<String, Object>) hospitals.list().get(0);
        assertThat(closest).containsEntry("isClosest", true).containsKey("distance_km").containsKey("mapsUrl");
        assertThat(closest.get("name")).isEqualTo("Apollo Cradle & Children's Hospital");
    }

    @Test
    void authLifecycleWithRefreshRotationAndReuseDetection() throws Exception {
        String email = uniqueEmail();
        Res signup = post("/auth/signup", null, Map.of("email", email, "password", "Secret123!", "name", "Asha Rao",
                "phone", "+919800000001", "emergency_contact", "+919800000002"));
        assertThat(signup.status()).isEqualTo(201);
        assertThat(signup.body()).containsKeys("access_token", "token", "refresh_token", "expires_in", "user_id");
        assertThat((String) signup.body().get("user_id")).startsWith("usr_");
        assertThat(signup.map("user")).containsEntry("role", "PATIENT").containsEntry("full_name", "Asha Rao");

        Res duplicate = post("/auth/signup", null, Map.of("email", email.toUpperCase(), "password", "Secret123!",
                "name", "Dup"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.body()).containsEntry("detail", "Email already registered");

        assertThat(post("/auth/login", null, Map.of("email", email, "password", "wrong-pass")).status()).isEqualTo(401);
        Res login = post("/auth/login", null, Map.of("email", email, "password", "Secret123!"));
        assertThat(login.status()).isEqualTo(200);
        String access = (String) login.body().get("access_token");

        Res me = get("/auth/me", access);
        assertThat(me.body()).containsEntry("email", email).containsEntry("mobile", "+919800000001");
        Res anonymous = get("/auth/me", null);
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(anonymous.body()).containsEntry("detail", "Authentication required");

        // Emergency contact from sign-up was stored as the primary contact.
        assertThat(get("/auth/emergency-contacts", access).list()).hasSize(1);

        String refresh1 = (String) login.body().get("refresh_token");
        Res rotated = post("/auth/refresh", null, Map.of("refresh_token", refresh1));
        assertThat(rotated.status()).isEqualTo(200);
        String refresh2 = (String) rotated.body().get("refresh_token");
        assertThat(refresh2).isNotEqualTo(refresh1);
        assertThat(get("/auth/me", (String) rotated.body().get("access_token")).status()).isEqualTo(200);

        // Replaying the old token revokes the whole family, including the newest one.
        assertThat(post("/auth/refresh", null, Map.of("refresh_token", refresh1)).status()).isEqualTo(401);
        assertThat(post("/auth/refresh", null, Map.of("refresh_token", refresh2)).status()).isEqualTo(401);
    }

    @Test
    void validationErrorsAndRoleRules() throws Exception {
        Res weak = post("/auth/signup", null, Map.of("email", uniqueEmail(), "password", "short", "name", "X"));
        assertThat(weak.status()).isEqualTo(422);
        assertThat((String) weak.body().get("detail")).contains("password");
        assertThat(weak.body()).containsKey("errors");

        Res admin = post("/auth/signup", null, Map.of("email", uniqueEmail(), "password", "Secret123!", "name", "Eve",
                "role", "ADMIN"));
        assertThat(admin.status()).isEqualTo(403);

        Res staff = post("/auth/signup", null, Map.of("email", uniqueEmail(), "password", "Secret123!", "name", "Sam",
                "role", "staff"));
        assertThat(staff.map("user")).containsEntry("role", "HEALTHCARE_STAFF");
    }

    @Test
    void dangerReportTriggersEmergencyAndIsScopedToItsOwner() throws Exception {
        Res patient = signup("PATIENT", "+919811111111");
        String token = (String) patient.body().get("access_token");

        Res upload = upload(token, "anc_visit.txt", DANGER_REPORT);
        assertThat(upload.status()).isEqualTo(200);
        assertThat(upload.body()).containsEntry("risk_level", "DANGER").containsEntry("patient_name", "Meena Kumar")
                .containsEntry("age", 31).containsEntry("confirmation_status", "AUTO_EXECUTED");
        Map<String, Object> actions = upload.map("auto_actions");
        assertThat(actions).containsEntry("ambulance", "dispatched").containsEntry("family_alerted", true)
                .containsKey("emergency_id");
        assertThat(upload.map("outcome")).containsEntry("type", "DANGER");
        String reportId = (String) upload.body().get("report_id");
        assertThat(reportId).startsWith("rep_");

        Res detail = get("/reports/" + reportId, token);
        assertThat(detail.body()).containsEntry("risk_level", "DANGER").containsKey("indicators");
        assertThat(get("/reports/" + reportId + "/file", token).raw()).contains("Meena Kumar");

        Res dashboard = get("/dashboard/", token);
        assertThat(dashboard.map("ai_health_status")).containsEntry("system_state", "ALERT")
                .containsEntry("danger_reports", 1);
        assertThat(dashboard.body().get("emergency_status")).isNotNull();
        Res compact = get("/dashboard/" + patient.body().get("user_id"), token);
        assertThat(compact.body()).containsEntry("health_status", "Critical")
                .containsEntry("emergency_status", "Ambulance on the way");

        // Another patient cannot read it; a doctor can.
        String other = (String) signup("PATIENT", null).body().get("access_token");
        assertThat(get("/reports/" + reportId, other).status()).isEqualTo(403);
        assertThat(get("/reports/all", other).status()).isEqualTo(403);
        String doctor = (String) signup("DOCTOR", null).body().get("access_token");
        assertThat(get("/reports/" + reportId, doctor).status()).isEqualTo(200);
        assertThat(get("/reports/all", doctor).status()).isEqualTo(200);
        assertThat(get("/emergency/open", doctor).list()).isNotEmpty();

        Res audit = get("/agent/log/" + reportId, token);
        List<Object> phases = audit.list().stream().map(o -> (Object) ((Map<?, ?>) o).get("phase")).toList();
        assertThat(phases).containsExactly("PERCEPTION", "REASONING", "ACTING");
    }

    @Test
    void passwordResetWithSixDigitCodeLocksAfterFiveWrongGuesses() throws Exception {
        Res signup = signup("PATIENT", null);
        String email = (String) ((Map<?, ?>) signup.body().get("user")).get("email");

        String first = requestResetCode(email);
        assertThat(first).matches("\\d{6}");
        String code = requestResetCode(email); // a new code cancels the previous one
        if (!code.equals(first)) {
            assertThat(reset(email, first, "BrandNew123").status()).isEqualTo(400);
        }
        // Another user's e-mail with this code fails.
        assertThat(reset("someone-else@example.com", code, "BrandNew123").status()).isEqualTo(400);

        String wrong = code.equals("000000") ? "111111" : "000000";
        for (int i = 0; i < 4; i++) {
            assertThat(reset(email, wrong, "BrandNew123").status()).isEqualTo(400);
        }
        // The 5th wrong guess (or 4th, if the cancelled code counted) uses up the code; the right one then fails too.
        reset(email, wrong, "BrandNew123");
        assertThat(reset(email, code, "BrandNew123").status()).isEqualTo(400);

        String fresh = requestResetCode(email);
        assertThat(reset(email, fresh.substring(0, 3) + " " + fresh.substring(3), "BrandNew123").status())
                .isEqualTo(200);
        assertThat(post("/auth/login", null, Map.of("email", email, "password", "BrandNew123")).status()).isEqualTo(200);
        assertThat(reset(email, fresh, "Another123").status()).as("codes are single-use").isEqualTo(400);
    }

    @Test
    void googleSignInCreatesPatientOrSignsInExistingAccount() throws Exception {
        String newEmail = uniqueEmail();
        Mockito.doReturn(new GoogleIdTokenVerifier.Identity("g-1", newEmail.toUpperCase(), "Asha Google"))
                .when(google).verify("new-user-token");
        Res created = post("/auth/google", null, Map.of("id_token", "new-user-token"));
        assertThat(created.status()).as(created.raw()).isEqualTo(200);
        assertThat(created.map("user")).containsEntry("email", newEmail).containsEntry("full_name", "Asha Google")
                .containsEntry("role", "PATIENT");
        String token = (String) created.body().get("access_token");
        assertThat(get("/auth/me", token).status()).isEqualTo(200);

        // Signing in again reuses the same account.
        Res again = post("/auth/google", null, Map.of("id_token", "new-user-token"));
        assertThat(again.map("user").get("id")).isEqualTo(created.map("user").get("id"));

        // Someone who registered with a password can also use Google with the same e-mail.
        Res signup = signup("PATIENT", null);
        String email = (String) signup.map("user").get("email");
        Mockito.doReturn(new GoogleIdTokenVerifier.Identity("g-2", email, "Other Name"))
                .when(google).verify("existing-user-token");
        Res linked = post("/auth/google", null, Map.of("id_token", "existing-user-token"));
        assertThat(linked.status()).isEqualTo(200);
        assertThat(linked.map("user").get("id")).isEqualTo(signup.map("user").get("id"));

        Mockito.doThrow(ApiException.unauthorized("Google sign-in failed.")).when(google).verify("bad-token");
        assertThat(post("/auth/google", null, Map.of("id_token", "bad-token")).status()).isEqualTo(401);
        assertThat(post("/auth/google", null, Map.of()).status()).isEqualTo(400);
    }

    private String requestResetCode(String email) throws Exception {
        Mockito.clearInvocations(notifications);
        assertThat(post("/auth/forgot-password", null, Map.of("email", email)).status()).isEqualTo(200);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        Mockito.verify(notifications).sendEmail(Mockito.eq(email), Mockito.anyString(), body.capture());
        var m = java.util.regex.Pattern.compile("\\b(\\d{6})\\b").matcher(body.getValue());
        assertThat(m.find()).as(body.getValue()).isTrue();
        return m.group(1);
    }

    private Res reset(String email, String code, String newPassword) throws Exception {
        return post("/auth/reset-password", null, Map.of("email", email, "token", code, "new_password", newPassword));
    }

    @Test
    void warningReportAutoSchedulesAppointmentThatUserConfirms() throws Exception {
        String token = (String) signup("PATIENT", null).body().get("access_token");

        Res upload = upload(token, "checkup.txt", WARNING_REPORT);
        assertThat(upload.body()).containsEntry("risk_level", "WARNING").containsEntry("requires_confirmation", true);
        assertThat(upload.map("auto_actions")).containsEntry("appointment_auto_booked", true)
                .containsEntry("status", "PENDING_CONFIRMATION");
        String reportId = (String) upload.body().get("report_id");

        Res confirm = post("/reports/" + reportId + "/confirm", token, Map.of("confirm", true));
        assertThat(confirm.body()).containsEntry("confirmation_status", "CONFIRMED");
        @SuppressWarnings("unchecked")
        Map<String, Object> appt = (Map<String, Object>) get("/appointments", token).list().get(0);
        assertThat(appt).containsEntry("status", "CONFIRMED").containsKeys("doctor", "hospital", "time", "date");

        // A personal question gets her own value from the latest report, not only general advice.
        Res mine = post("/maya/chat", token, Map.of("message", "Is my hemoglobin low?"));
        assertThat((String) mine.body().get("reply")).contains("From your latest report").contains("10.6 g/dL")
                .contains("outside the normal range").contains("Boosting Hemoglobin");
        Res general = post("/maya/chat", token, Map.of("message", "What is hemoglobin?"));
        assertThat((String) general.body().get("reply")).doesNotContain("From your latest report");
    }

    @Test
    void rejectsNonPregnancyDocumentsAndUnsupportedFiles() throws Exception {
        String token = (String) signup("PATIENT", null).body().get("access_token");
        Res invoice = upload(token, "bill.txt", "Invoice no 42. Total amount payable 1200 INR. Thank you.");
        assertThat(invoice.status()).isEqualTo(400);
        assertThat(invoice.body()).containsEntry("detail", ReportService.INVALID_DOCUMENT);

        Res exe = upload(token, "virus.exe", "MZ...");
        assertThat(exe.status()).isEqualTo(400);
        assertThat((String) exe.body().get("detail")).startsWith("Unsupported file type");
    }

    @Test
    void mayaHealthTrackingBookingAndEmergency() throws Exception {
        Res patient = signup("PATIENT", null);
        String token = (String) patient.body().get("access_token");

        Res chat = post("/maya/chat", token, Map.of("message", "Is coffee safe during pregnancy?"));
        assertThat((String) chat.body().get("reply")).contains("Caffeine");
        assertThat(chat.body()).containsEntry("latest_risk", "N/A").containsEntry("answered_by", "rules");
        assertThat(get("/maya/ai/status", token).status()).isEqualTo(403);
        assertThat(get("/maya/chat/history", token).list()).hasSize(2);
        assertThat(get("/maya/chat/history/grouped", token).body()).containsKeys("today", "yesterday", "earlier");

        Res metrics = post("/health-tracking/metrics", token, Map.of("hemoglobin", 10.2, "systolic_bp", 142,
                "diastolic_bp", 92, "blood_glucose", 96, "weight_kg", 61.5));
        assertThat(metrics.status()).isEqualTo(201);
        assertThat(get("/health-tracking/summary", token).body()).containsEntry("hemoglobin_status", "Low")
                .containsEntry("blood_pressure_status", "High").containsKey("cards");
        assertThat(post("/health-tracking/metrics", token, Map.of("hemoglobin", 10.2, "systolic_bp", 1420,
                "diastolic_bp", 92, "blood_glucose", 96, "weight_kg", 61.5)).status()).isEqualTo(422);

        String date = LocalDate.now().plusDays(3).toString();
        Res booked = post("/appointments/book", token, Map.of("preferred_date", date, "preferred_time", "11:15 AM"));
        assertThat(booked.body()).containsEntry("status", "booked").containsEntry("date", date)
                .containsEntry("time", "11:15 AM");

        Res sos = post("/emergency/trigger", token, Map.of("location", "Home", "severity", "high"));
        assertThat(sos.body()).containsEntry("ambulance", "dispatched").containsEntry("family_notified", false)
                .containsKey("eta_minutes");
        String emergencyId = (String) sos.body().get("emergency_id");
        assertThat(post("/emergency/" + emergencyId + "/resolve", token, Map.of()).body())
                .containsEntry("status", "RESOLVED");

        Res twin = post("/twin/create", token, Map.of("age", 30, "bp_history", List.of("150/95", "165/105"),
                "hemoglobin", 11.5, "diabetes", false));
        assertThat(twin.body()).containsEntry("risk_prediction", "High chance of preeclampsia");

        Res device = post("/devices", token, Map.of("platform", "android", "push_token", "fcm-" + UUID.randomUUID()));
        assertThat(device.body()).containsEntry("platform", "ANDROID");
    }

    @Test
    void mayaWebSocketRequiresValidToken() throws Exception {
        String token = (String) signup("PATIENT", null).body().get("access_token");
        CompletableFuture<String> reply = new CompletableFuture<>();
        WebSocket ws = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/maya/ws?token=" + token), new WebSocket.Listener() {
                    private final StringBuilder buf = new StringBuilder();

                    @Override
                    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                        buf.append(data);
                        if (last) {
                            reply.complete(buf.toString());
                        }
                        webSocket.request(1);
                        return null;
                    }
                }).get(5, TimeUnit.SECONDS);
        ws.sendText("hello maya", true);
        Map<String, Object> body = JSON.readValue(reply.get(10, TimeUnit.SECONDS), Map.class);
        assertThat((String) body.get("reply")).contains("I'm Maya");
        ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");

        CompletableFuture<WebSocket> bad = http.newWebSocketBuilder()
                .buildAsync(URI.create("ws://localhost:" + port + "/maya/ws?token=invalid"), new WebSocket.Listener() {
                });
        assertThat(bad).failsWithin(5, TimeUnit.SECONDS).withThrowableOfType(java.util.concurrent.ExecutionException.class);
    }

    @Test
    void legacyPythonPasswordHashesStillWorkAndAreUpgraded() throws Exception {
        String email = uniqueEmail();
        String salt = "0123456789abcdef0123456789abcdef";
        String legacyHash = salt + "$" + com.precare.auth.PasswordHasher.sha256Hex(salt + ":OldPassw0rd");
        jdbc.update("""
                INSERT INTO users (public_id, email, full_name, password_hash, role, auth_provider, is_active, created_at, updated_at)
                VALUES (?, ?, 'Migrated User', ?, 'PATIENT', 'LOCAL', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """, "usr_migrated" + UUID.randomUUID().toString().substring(0, 8), email, legacyHash);

        assertThat(post("/auth/login", null, Map.of("email", email, "password", "OldPassw0rd")).status()).isEqualTo(200);
        String upgraded = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = ?", String.class, email);
        assertThat(upgraded).startsWith("$2");
        assertThat(post("/auth/login", null, Map.of("email", email, "password", "OldPassw0rd")).status()).isEqualTo(200);
    }

    // --------------------------------------------------------------------------- helpers

    private Res signup(String role, String emergencyPhone) throws Exception {
        var body = new java.util.HashMap<String, Object>(Map.of("email", uniqueEmail(), "password", "Secret123!",
                "name", role.charAt(0) + role.substring(1).toLowerCase() + " Tester", "role", role));
        if (emergencyPhone != null) {
            body.put("emergency_contact", emergencyPhone);
        }
        Res r = post("/auth/signup", null, body);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return r;
    }

    private static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private Res get(String path, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).GET();
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return send(b.build());
    }

    private Res post(String path, String token, Object body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return send(b.build());
    }

    private Res upload(String token, String filename, String content) throws Exception {
        String boundary = "----precare" + UUID.randomUUID();
        String payload = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: text/plain\r\n\r\n" + content + "\r\n"
                + "--" + boundary + "--\r\n";
        HttpRequest req = HttpRequest.newBuilder(uri("/reports/upload"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .build();
        return send(req);
    }

    @SuppressWarnings("unchecked")
    private Res send(HttpRequest req) throws Exception {
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (CompletionException e) {
            throw e;
        }
        String raw = res.body();
        Object parsed = null;
        if (raw != null && !raw.isBlank() && (raw.startsWith("{") || raw.startsWith("["))) {
            parsed = JSON.readValue(raw, Object.class);
        }
        return new Res(res.statusCode(), parsed instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of(),
                parsed instanceof List<?> l ? (List<Object>) l : List.of(), raw);
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
