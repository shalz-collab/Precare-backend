package com.precare.notify;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
    private final boolean logEmailBodies;

    /**
     * @param logEmailBodies local development only (PRECARE_DEV_LOG_EMAIL_BODIES=true): prints e-mail
     *                       bodies, e.g. password-reset codes, so the reset flow can be tested
     *                       without an e-mail provider. Never enable it where real users sign in.
     */
    public LoggingNotificationService(DeviceRepository devices,
                                      @Value("${precare.dev.log-email-bodies:false}") boolean logEmailBodies) {
        this.devices = devices;
        this.logEmailBodies = logEmailBodies;
        if (logEmailBodies) {
            log.warn("[notify] precare.dev.log-email-bodies is ON: e-mail bodies (including reset codes) are logged");
        }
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
        // The body may contain a reset token: log the subject only, unless explicitly enabled for dev.
        if (logEmailBodies) {
            log.warn("[notify][dev] e-mail to {} subject='{}' body='{}'", to, subject, body);
        } else {
            log.info("[notify] e-mail queued, subject='{}'", subject);
        }
    }

    @Override
    public void pushToUser(Long userId, String title, String body) {
        var targets = devices.findByUserId(userId);
        log.info("[notify] push '{}' to {} device(s) of user {}", title, targets.size(), userId);
    }
}
