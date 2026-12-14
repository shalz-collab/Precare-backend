package com.precare.notify;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.precare.devices.DeviceRepository;

/**
 * Development stand-in: records what would be sent. In production, add a real implementation
 * of {@link NotificationService} annotated with {@code @Primary}.
 */
@Service
public class LoggingNotificationService implements NotificationService {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationService.class);

    private final DeviceRepository devices;

    public LoggingNotificationService(DeviceRepository devices) {
        this.devices = devices;
    }

    @Override
    public void sendSms(List<String> phoneNumbers, String message) {
        if (phoneNumbers.isEmpty()) {
            log.warn("[notify] SMS skipped: no phone numbers. message={}", message);
            return;
        }
        log.info("[notify] SMS to {} recipient(s): {}", phoneNumbers.size(), message);
    }

    @Override
    public void sendEmail(String to, String subject, String body) {
        // The body may contain a reset token: log the subject only, never the body.
        log.info("[notify] e-mail queued, subject='{}'", subject);
    }

    @Override
    public void pushToUser(Long userId, String title, String body) {
        var targets = devices.findByUserId(userId);
        log.info("[notify] push '{}' to {} device(s) of user {}", title, targets.size(), userId);
    }
}
