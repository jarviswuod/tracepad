package com.tracepad.auth;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import com.tracepad.config.TracepadProperties;

/** Sends the reset email through Spring Mail. Locally the SMTP server is Mailpit. */
@Component
class PasswordResetMailer {
    private final JavaMailSender sender;
    private final TracepadProperties.Mail config;
    private final java.time.Duration ttl;

    PasswordResetMailer(JavaMailSender sender, TracepadProperties props) {
        this.sender = sender;
        this.config = props.mail();
        this.ttl = props.auth().resetTtl();
    }

    void send(String to, String token) {
        String base = config.webBaseUrl().replaceAll("/+$", "");
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(config.from());
        message.setTo(to);
        message.setSubject("Reset your Tracepad password");
        message.setText("""
                Someone asked to reset the password of your Tracepad account.

                Open this link to choose a new password. It works once and expires in %d minutes:
                %s/reset-password?token=%s

                Setting a new password logs you out on every device.
                If you didn't ask for this, ignore this email. Your password stays the same.
                """.formatted(ttl.toMinutes(), base, token));
        sender.send(message);
    }
}
