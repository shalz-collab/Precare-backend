package com.precare.notify;

import java.util.List;

/**
 * Outbound notifications (SMS / e-mail / push). The default implementation only logs; plug in
 * a real provider (Twilio, SES, FCM for Android, APNs for iOS) by providing another bean.
 */
public interface NotificationService {

    /** A message to one or more phone numbers (emergency contacts, on-call doctor). */
    void sendSms(List<String> phoneNumbers, String message);

    void sendEmail(String to, String subject, String body);

    /** Push to every registered device of a user, whatever its platform. */
    void pushToUser(Long userId, String title, String body);
}
