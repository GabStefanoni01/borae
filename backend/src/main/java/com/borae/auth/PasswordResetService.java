package com.borae.auth;

import com.borae.auth.dto.PasswordResetConfirmRequest;
import com.borae.identity.UserAccount;
import com.borae.identity.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

@Service
public class PasswordResetService {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String GENERIC_MESSAGE =
            "Se existir uma conta associada a esse e-mail, enviaremos as instruções para redefinir a senha.";

    private final UserAccountRepository users;
    private final PasswordResetTokenRepository tokens;
    private final PasswordEncoder passwordEncoder;
    private final PasswordResetEmailSender emailSender;
    private final String frontendUrl;

    public PasswordResetService(
            UserAccountRepository users,
            PasswordResetTokenRepository tokens,
            PasswordEncoder passwordEncoder,
            ObjectProvider<PasswordResetEmailSender> emailSender,
            @Value("${app.password-reset.frontend-url:http://localhost:4200}") String frontendUrl
    ) {
        this.users = users;
        this.tokens = tokens;
        this.passwordEncoder = passwordEncoder;
        this.emailSender = emailSender.getIfAvailable();
        log.info("Password reset email sender initialized: configured={}", this.emailSender != null);
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    @Transactional
    public String requestReset(String email) {
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        var candidate = users.findByEmail(normalized);
        if (candidate.isEmpty()) {
            log.info("Password reset request stopped: account was not found.");
            return GENERIC_MESSAGE;
        }
        if (!candidate.get().isActive()) {
            log.info("Password reset request stopped: account is inactive.");
            return GENERIC_MESSAGE;
        }
        log.info("Password reset request reached an active account.");
        if (emailSender == null) {
            log.error("Password reset email was not sent: no email sender is configured.");
            return GENERIC_MESSAGE;
        }

        UserAccount user = candidate.get();
        tokens.deleteAllByUserId(user.getId());

        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokens.save(new PasswordResetToken(
                user.getId(), sha256(rawToken), Instant.now().plus(30, ChronoUnit.MINUTES)
        ));
        log.info("Password reset token persisted; attempting provider delivery.");

        String resetUrl = frontendUrl + "/redefinir-senha?token=" + rawToken;
        try {
            emailSender.sendPasswordReset(user.getEmail(), resetUrl);
            log.info("Password reset provider call completed without an HTTP error.");
        } catch (RuntimeException exception) {
            // Registra a falha apenas no servidor, sem expor dados da conta ou do token.
            log.error("Password reset email delivery request failed through the configured provider.", exception);
            tokens.deleteAllByUserId(user.getId());
        }
        return GENERIC_MESSAGE;
    }

    @Transactional
    public void confirmReset(PasswordResetConfirmRequest request) {
        if (!request.hasValidBcryptUtf8Length()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A senha excede o limite permitido.");
        }
        String hash = sha256(request.token());
        PasswordResetToken token = tokens.findValidForUpdate(hash, Instant.now())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Token inválido ou expirado."));

        UserAccount user = users.findById(token.getUserId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "Token inválido ou expirado."));
        user.updatePasswordHash(passwordEncoder.encode(request.newPassword()));
        token.markUsed(Instant.now());
        // Mantém o token atual (já gerenciado e marcado como usado) e remove apenas os demais.
        tokens.deleteAllByUserIdAndIdNot(user.getId(), token.getId());
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 indisponível", exception);
        }
    }
}
