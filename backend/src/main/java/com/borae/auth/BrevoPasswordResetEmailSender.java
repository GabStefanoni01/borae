package com.borae.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClientResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

@Component
@ConditionalOnProperty(name = "app.email.brevo.api-key")
public class BrevoPasswordResetEmailSender implements PasswordResetEmailSender {
    private static final Logger log = LoggerFactory.getLogger(BrevoPasswordResetEmailSender.class);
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
        log.info("Brevo sender initialized: apiKeyPresent={}, senderAddressPresent={}",
                !apiKey.isBlank(), !from.isBlank());
    }

    @Override
    public void sendPasswordReset(String recipient, String resetUrl) {
        if (apiKey.isBlank() || from.isBlank()) {
            throw new IllegalStateException("Brevo não está configurado.");
        }

        log.info("Submitting password reset email to Brevo.");
        try {
            var response = client.post()
                .uri("/smtp/email")
                .contentType(MediaType.APPLICATION_JSON)
                .header("api-key", apiKey)
                .body(Map.of(
                        "sender", Map.of("name", "Boraê", "email", extractEmail(from)),
                        "to", List.of(Map.of("email", recipient)),
                        "subject", "Redefinição de senha — Boraê",
                        "htmlContent", buildHtmlContent(resetUrl)
                ))
                .retrieve()
                .toBodilessEntity();
            log.info("Brevo accepted password reset email request: httpStatus={}", response.getStatusCode().value());
        } catch (RestClientResponseException exception) {
            log.error("Brevo rejected password reset email request: httpStatus={}",
                    exception.getStatusCode().value());
            throw exception;
        }
    }

    private static String buildHtmlContent(String resetUrl) {
        String safeUrl = resetUrl.replace("&", "&amp;").replace("\"", "&quot;")
                .replace("<", "&lt;").replace(">", "&gt;");
        return """
                <!doctype html>
                <html lang="pt-BR">
                  <head>
                    <meta charset="UTF-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1.0">
                    <meta name="color-scheme" content="light">
                    <title>Redefina sua senha | Boraê</title>
                  </head>
                  <body style="margin:0;padding:0;background-color:#f5f2ed;font-family:Arial,Helvetica,sans-serif;color:#242321;">
                    <div style="display:none;font-size:1px;color:#f5f2ed;line-height:1px;max-height:0;max-width:0;opacity:0;overflow:hidden;">
                      Recebemos seu pedido. Crie uma nova senha para voltar ao Boraê.
                    </div>
                    <table role="presentation" cellpadding="0" cellspacing="0" border="0" width="100%" style="background-color:#f5f2ed;">
                      <tr>
                        <td align="center" style="padding:38px 16px;">
                          <table role="presentation" cellpadding="0" cellspacing="0" border="0" width="600" style="width:100%;max-width:600px;background:#ffffff;border-radius:20px;overflow:hidden;">
                            <tr>
                              <td style="padding:30px 40px;background:#191919;">
                                <div style="font-size:27px;line-height:1;font-weight:800;letter-spacing:-1.2px;color:#ffffff;">bora<span style="color:#ff792e;">ê</span><span style="font-size:10px;letter-spacing:2px;color:#c9c6c1;margin-left:9px;font-weight:600;">SUA PRÓXIMA DESCOBERTA</span></div>
                              </td>
                            </tr>
                            <tr>
                              <td style="padding:42px 40px 16px;">
                                <div style="display:inline-block;padding:7px 11px;border-radius:30px;background:#fff0e6;color:#bd4c0a;font-size:11px;line-height:1;font-weight:700;letter-spacing:1px;text-transform:uppercase;">Segurança da conta</div>
                                <h1 style="margin:20px 0 14px;font-size:30px;line-height:1.2;letter-spacing:-.8px;color:#242321;">Vamos criar uma nova senha?</h1>
                                <p style="margin:0;color:#66635e;font-size:15px;line-height:1.75;">Recebemos uma solicitação para redefinir a senha da sua conta Boraê. Para continuar, clique no botão abaixo.</p>
                              </td>
                            </tr>
                            <tr>
                              <td align="left" style="padding:22px 40px 12px;">
                                <a href="{{RESET_URL}}" target="_blank" style="display:inline-block;padding:16px 25px;border-radius:12px;background:#f36b21;color:#ffffff;text-decoration:none;font-size:15px;font-weight:700;">Criar nova senha&nbsp; &rarr;</a>
                              </td>
                            </tr>
                            <tr>
                              <td style="padding:18px 40px 34px;">
                                <p style="margin:0 0 10px;color:#77736d;font-size:12px;line-height:1.6;">O link é válido por <strong style="color:#393632;">30 minutos</strong> e só pode ser usado uma vez.</p>
                                <p style="margin:0 0 8px;color:#77736d;font-size:12px;line-height:1.6;">Se o botão não funcionar, copie e cole este endereço no navegador:</p>
                                <p style="margin:0;word-break:break-all;color:#c65b1d;font-size:12px;line-height:1.6;"><a href="{{RESET_URL}}" target="_blank" style="color:#c65b1d;">{{RESET_URL}}</a></p>
                              </td>
                            </tr>
                            <tr>
                              <td style="padding:24px 40px;background:#faf8f5;border-top:1px solid #eeeae4;">
                                <p style="margin:0 0 8px;color:#5f5b55;font-size:12px;line-height:1.6;"><strong>Não foi você?</strong> Pode ignorar este e-mail. Sua senha continuará a mesma enquanto o link não for utilizado.</p>
                                <p style="margin:0;color:#9a958d;font-size:11px;line-height:1.6;">Mensagem automática de segurança. Por favor, não responda a este e-mail.</p>
                                <p style="margin:18px 0 0;color:#9a958d;font-size:11px;">© 2026 Boraê · Feito para descobrir.</p>
                              </td>
                            </tr>
                          </table>
                        </td>
                      </tr>
                    </table>
                  </body>
                </html>
                """.replace("{{RESET_URL}}", safeUrl);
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
