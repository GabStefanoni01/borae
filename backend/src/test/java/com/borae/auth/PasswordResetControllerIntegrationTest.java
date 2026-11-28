package com.borae.auth;

import com.borae.identity.UserAccount;
import com.borae.identity.UserAccountRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PasswordResetControllerIntegrationTest {
    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserAccountRepository users;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired PasswordResetTokenRepository resetTokens;

    @MockBean PasswordResetEmailSender emailSender;

    @BeforeEach
    void clean() {
        resetTokens.deleteAll();
        users.deleteAll();
        reset(emailSender);
    }

    @Test
    void shouldSendGenericResponseAndAllowOneTimePasswordReset() throws Exception {
        String email = "reset-" + UUID.randomUUID() + "@example.com";
        UserAccount user = users.save(new UserAccount("Pessoa Teste", email, passwordEncoder.encode("senha-antiga-123")));

        mockMvc.perform(post("/api/v1/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email))))
                .andExpect(status().isAccepted());

        var captor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendPasswordReset(eq(email), captor.capture());
        Matcher matcher = Pattern.compile("[?&]token=([^&]+)").matcher(captor.getValue());
        assertThat(matcher.find()).isTrue();
        String token = matcher.group(1);

        String confirm = objectMapper.writeValueAsString(Map.of(
                "token", token,
                "newPassword", "senha-nova-123"
        ));
        mockMvc.perform(post("/api/v1/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirm))
                .andExpect(status().isNoContent());

        UserAccount updated = users.findById(user.getId()).orElseThrow();
        assertThat(passwordEncoder.matches("senha-nova-123", updated.getPasswordHash())).isTrue();

        mockMvc.perform(post("/api/v1/auth/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirm))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldReturnSameMessageForUnknownEmail() throws Exception {
        String knownEmail = "known-" + UUID.randomUUID() + "@example.com";
        users.save(new UserAccount("Pessoa Teste", knownEmail, passwordEncoder.encode("senha-antiga-123")));

        String known = mockMvc.perform(post("/api/v1/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", knownEmail))))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        String unknown = mockMvc.perform(post("/api/v1/auth/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", "missing-" + UUID.randomUUID() + "@example.com"))))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(known).get("message").asText())
                .isEqualTo(objectMapper.readTree(unknown).get("message").asText());
    }
}
