package com.precare.reports;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.precare.common.ApiException;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/reports")
@Tag(name = "Reports")
public class ReportController {

    public record ConfirmRequest(@NotNull Boolean confirm) {
    }

    private final ReportService service;
    private final FileStorage storage;

    public ReportController(ReportService service, FileStorage storage) {
        this.service = service;
        this.storage = storage;
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a report (PDF, DOCX, image or text); it is triaged and acted on immediately")
    public Map<String, Object> upload(@AuthenticationPrincipal CurrentUser me,
                                      @RequestPart("file") MultipartFile file,
                                      @RequestParam(name = "user_id", required = false) String userId,
                                      @RequestParam(name = "patient_name", required = false) String patientName,
                                      @RequestParam(name = "lat", required = false) Double lat,
                                      @RequestParam(name = "lon", required = false) Double lon) {
        return service.upload(me, file, userId, patientName, lat, lon);
    }

    /** Clinician view of the latest reports across all patients. */
    @GetMapping("/all")
    @PreAuthorize("hasAnyRole('DOCTOR','EMERGENCY','HEALTHCARE_STAFF','ADMIN')")
    public Map<String, Object> all(@RequestParam(defaultValue = "200") int limit) {
        return service.listAll(Math.min(Math.max(limit, 1), 500));
    }

    @GetMapping("/user/{userId}")
    public Map<String, Object> forUser(@AuthenticationPrincipal CurrentUser me, @PathVariable String userId) {
        return service.listForUser(me, userId);
    }

    @GetMapping
    public Map<String, Object> mine(@AuthenticationPrincipal CurrentUser me) {
        return service.listForUser(me, null);
    }

    @GetMapping("/{reportId}")
    public Map<String, Object> get(@AuthenticationPrincipal CurrentUser me, @PathVariable String reportId) {
        return service.detail(me, reportId);
    }

    /** The original uploaded file, for authorised users only. */
    @GetMapping("/{reportId}/file")
    public ResponseEntity<Resource> file(@AuthenticationPrincipal CurrentUser me, @PathVariable String reportId)
            throws IOException {
        Report r = service.load(me, reportId);
        Path path = storage.resolve(r.getStorageKey());
        if (!Files.exists(path)) {
            throw ApiException.notFound("File no longer available");
        }
        MediaType type = r.getContentType() == null ? MediaType.APPLICATION_OCTET_STREAM
                : MediaType.parseMediaType(r.getContentType());
        return ResponseEntity.ok()
                .contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(r.getFilename()).build().toString())
                .body(new FileSystemResource(path));
    }

    @PostMapping("/{reportId}/confirm")
    public Map<String, Object> confirm(@AuthenticationPrincipal CurrentUser me, @PathVariable String reportId,
                                       @RequestBody ConfirmRequest body) {
        return service.confirm(me, reportId, Boolean.TRUE.equals(body.confirm()));
    }

    @PostMapping("/{reportId}/extract")
    public Map<String, Object> extract(@AuthenticationPrincipal CurrentUser me, @PathVariable String reportId) {
        return service.reExtract(me, reportId);
    }
}
