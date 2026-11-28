package com.borae.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record PasswordResetConfirmRequest(
        @NotBlank @Size(max = 128) String token,
        @NotBlank @Size(min = 8, max = 72) String newPassword
) {
    public boolean hasValidBcryptUtf8Length() {
        return newPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 72;
    }
}
