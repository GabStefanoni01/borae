package com.borae.auth;

public interface PasswordResetEmailSender {
    void sendPasswordReset(String recipient, String resetUrl);
}
