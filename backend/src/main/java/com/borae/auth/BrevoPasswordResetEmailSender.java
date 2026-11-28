package com.borae.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.email.brevo.api-key")
public class BrevoPasswordResetEmailSender implements PasswordResetEmailSender {
    private final RestClient client;
    private final String apiKey;
    private final String from;

    public BrevoPasswordResetEmailSender(
            @Value("${app.email.brevo.api-key:}") String apiKey,
            @Value("${app.email.from:}") String from
    ) {
        this.apiKey = apiKey;
        this.from = from;
        this.client = RestClient.builder().baseUrl("https://api.brevo.com/v3").build();
    }

    @Override
    public void sendPasswordReset(String recipient, String resetUrl) {
        if (apiKey.isBlank() || from.isBlank()) {
            throw new IllegalStateException("Brevo não está configurado.");
        }

        client.post()
                .uri("/smtp/email")
                .contentType(MediaType.APPLICATION_JSON)
                .header("api-key", apiKey)
                .body(Map.of(
                        "sender", Map.of("name", "Boraê", "email", extractEmail(from)),
                        "to", List.of(Map.of("email", recipient)),
                        "subject", "Redefinição de senha — Boraê",
                        "htmlContent", "<p>Recebemos uma solicitação para redefinir sua senha.</p>"
                                + "<p><a href=\"" + resetUrl + "\">Criar nova senha</a></p>"
                                + "<p>Este link expira em 30 minutos. Se você não solicitou, ignore este e-mail.</p>"
                ))
                .retrieve()
                .toBodilessEntity();
    }

    private static String extractEmail(String from) {
        int open = from.lastIndexOf('<');
        int close = from.lastIndexOf('>');
        if (open >= 0 && close > open) {
            return from.substring(open + 1, close).trim();
        }
        return from.trim();
    }
}
