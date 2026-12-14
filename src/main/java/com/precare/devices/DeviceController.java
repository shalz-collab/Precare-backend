package com.precare.devices;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.precare.common.ApiException;
import com.precare.security.CurrentUser;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Register an app installation for push notifications (APNs token on iOS, FCM token on Android). */
@RestController
@RequestMapping("/devices")
@Tag(name = "Devices")
public class DeviceController {

    public record RegisterDeviceRequest(
            @NotBlank String platform,
            @NotBlank @Size(max = 512) String pushToken,
            @Size(max = 40) String appVersion) {
    }

    public record DeviceView(Long id, String platform, String pushToken, String appVersion,
                             Instant createdAt, Instant lastSeenAt) {
        static DeviceView of(Device d) {
            return new DeviceView(d.getId(), d.getPlatform().name(), d.getPushToken(), d.getAppVersion(),
                    d.getCreatedAt(), d.getLastSeenAt());
        }
    }

    private final DeviceRepository devices;

    public DeviceController(DeviceRepository devices) {
        this.devices = devices;
    }

    @PostMapping
    @Transactional
    public DeviceView register(@AuthenticationPrincipal CurrentUser me, @Valid @RequestBody RegisterDeviceRequest body) {
        Device.Platform platform;
        try {
            platform = Device.Platform.valueOf(body.platform().trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("platform must be one of IOS, ANDROID, WEB");
        }
        // A token belongs to one installation; if the device changed hands, it moves to the new user.
        Device device = devices.findByPushToken(body.pushToken())
                .map(d -> {
                    d.refresh(me.id(), platform, body.appVersion());
                    return d;
                })
                .orElseGet(() -> devices.save(new Device(me.id(), platform, body.pushToken(), body.appVersion())));
        return DeviceView.of(device);
    }

    @GetMapping
    public List<DeviceView> list(@AuthenticationPrincipal CurrentUser me) {
        return devices.findByUserId(me.id()).stream().map(DeviceView::of).toList();
    }

    @DeleteMapping("/{pushToken}")
    @Transactional
    public Map<String, Object> unregister(@AuthenticationPrincipal CurrentUser me, @PathVariable String pushToken) {
        devices.findByPushToken(pushToken)
                .filter(d -> d.getUserId().equals(me.id()))
                .ifPresent(devices::delete);
        return Map.of("status", "removed");
    }
}
