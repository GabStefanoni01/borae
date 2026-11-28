package com.borae.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.email.resend.api-key")
public class ResendPasswordResetEmailSender implements PasswordResetEmailSender {
    private final RestClient client;
    private final String apiKey;
    private final String from;

    public ResendPasswordResetEmailSender(
            @Value("${app.email.resend.api-key:}") String apiKey,
            @Value("${app.email.from:}") String from
    ) {
        this.apiKey = apiKey;
        this.from = from;
        this.client = RestClient.builder().baseUrl("https://api.resend.com").build();
    }

    @Override
    public void sendPasswordReset(String recipient, String resetUrl) {
        if (apiKey.isBlank() || from.isBlank()) {
            throw new IllegalStateException("Resend não está configurado.");
        }
        client.post()
                .uri("/emails")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Authorization", "Bearer " + apiKey)
                .body(Map.of(
                        "from", from,
                        "to", recipient,
                        "subject", "Redefinição de senha — Boraê",
                        "html", "<p>Recebemos uma solicitação para redefinir sua senha.</p>"
                                + "<p><a href=\"" + resetUrl + "\">Criar nova senha</a></p>"
                                + "<p>Este link expira em 30 minutos. Se você não solicitou, ignore este e-mail.</p>"
                ))
                .retrieve()
                .toBodilessEntity();
    }
}
