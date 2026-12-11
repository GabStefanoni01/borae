package com.borae.assistant;

import com.borae.assistant.AiProviderFailure.AiProviderException;
import com.borae.assistant.AiProviderFailure.FailureType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiProviderOrchestratorTest {

    @Mock private AiProvider gemini;
    @Mock private AiProvider grok;

    private AtomicLong clock;
    private AiProviderOrchestrator orchestrator;
    private AiProviderRequest request;

    @BeforeEach
    void setUp() {
        clock = new AtomicLong(TimeUnit.MILLISECONDS.toNanos(1_000_000L));
        lenient().when(gemini.id()).thenReturn(AiProviderId.GEMINI);
        lenient().when(grok.id()).thenReturn(AiProviderId.GROK);
        lenient().when(gemini.isAvailable()).thenReturn(true);
        lenient().when(grok.isAvailable()).thenReturn(true);
        orchestrator = new AiProviderOrchestrator(gemini, grok, AiProviderConfiguration.defaults(), clock::get);
        request = AiProviderRequest.forCatalog("Pergunta", "{\"restaurant\":\"Demo\"}", 500);
    }

    private void advanceMillis(long millis) {
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    @Test
    void returnsGeminiResponseAndNeverCallsUnapprovedProvider() {
        when(gemini.recommend(any())).thenReturn(
                AiProviderResponse.of(AiProviderId.GEMINI, "Resposta.", List.of(), 120, 40));
        AiProviderResponse result = orchestrator.recommend(request);
        assertEquals(AiProviderId.GEMINI, result.provider());
        assertFalse(result.usedFallbackProvider());
        verify(gemini).recommend(any());
        verifyNoInteractions(grok);
    }

    @Test
    void providerFailureIsReturnedWithoutCallingFallback() {
        when(gemini.recommend(any())).thenThrow(
                new AiProviderException(AiProviderId.GEMINI, FailureType.HTTP_5XX, 503, "Falha temporária"));
        AiProviderException error = assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
        assertEquals(FailureType.HTTP_5XX, error.getFailure().type());
        assertEquals(1, error.getAttemptUsages().size());
        assertEquals(AiProviderId.GEMINI, error.getAttemptUsages().getFirst().provider());
        verifyNoInteractions(grok);
    }

    @Test
    void safetyRefusalDoesNotOpenCircuitBreakerOrCallAnotherProvider() {
        when(gemini.recommend(any())).thenThrow(
                new AiProviderException(AiProviderId.GEMINI, FailureType.SAFETY_REFUSAL, "Recusa de segurança"));
        AiProviderException error = assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
        assertEquals(FailureType.SAFETY_REFUSAL, error.getFailure().type());
        assertEquals(AiProviderCircuitBreaker.State.CLOSED, orchestrator.primaryCircuitState());
        verifyNoInteractions(grok);
    }

    @Test
    void skipsCallWhenGlobalDeadlineHasExpired() {
        AiRequestDeadline deadline = AiRequestDeadline.start(1_000L, 500L, clock::get);
        advanceMillis(1_200L);
        AiProviderException error = assertThrows(AiProviderException.class,
                () -> orchestrator.recommend(request.withDeadline(deadline)));
        assertEquals(FailureType.TIMEOUT, error.getFailure().type());
        assertFalse(error.getFailure().attemptExecuted());
        assertTrue(error.getAttemptUsages().isEmpty());
        verify(gemini, never()).recommend(any());
        verify(grok, never()).recommend(any());
    }

    @Test
    void exhaustedTimeBudgetNeverTriggersFallback() {
        when(gemini.recommend(any())).thenAnswer(invocation -> {
            advanceMillis(14_800L);
            throw new AiProviderException(AiProviderId.GEMINI, FailureType.TIMEOUT, "Timeout");
        });
        AiProviderException error = assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
        assertEquals(FailureType.TIMEOUT, error.getFailure().type());
        assertEquals(1, error.getAttemptUsages().size());
        verifyNoInteractions(grok);
    }

    @Test
    void authAndConfigurationErrorsNeverTriggerFallback() {
        for (int status : List.of(401, 403, 400, 404)) {
            reset(gemini, grok);
            orchestrator.resetCircuitBreakers();
            when(gemini.isAvailable()).thenReturn(true);
            when(gemini.recommend(any())).thenThrow(
                    new AiProviderException(AiProviderId.GEMINI, FailureType.AUTH_OR_CONFIG_ERROR, status, "Erro de configuração"));
            AiProviderException error = assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
            assertEquals(FailureType.AUTH_OR_CONFIG_ERROR, error.getFailure().type());
            verifyNoInteractions(grok);
        }
    }

    @Test
    void distinguishesKnownZeroTokenUsageFromUnknownUsage() {
        when(gemini.recommend(any()))
                .thenReturn(AiProviderResponse.of(AiProviderId.GEMINI, "Zero conhecido.", List.of(), true, 0, 0, 0))
                .thenReturn(AiProviderResponse.of(AiProviderId.GEMINI, "Uso desconhecido.", List.of(), false, 0, 0, 0));
        AiProviderResponse known = orchestrator.recommend(request);
        AiProviderResponse unknown = orchestrator.recommend(request);
        assertTrue(known.attempts().getFirst().usageKnown());
        assertFalse(unknown.attempts().getFirst().usageKnown());
        verifyNoInteractions(grok);
    }

    @Test
    void opensAndRecoversGeminiCircuitBreakerWithoutUsingOtherProviders() {
        when(gemini.recommend(any())).thenThrow(
                new AiProviderException(AiProviderId.GEMINI, FailureType.HTTP_5XX, 502, "Falha"));
        for (int i = 0; i < 3; i++) {
            assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
        }
        assertEquals(AiProviderCircuitBreaker.State.OPEN, orchestrator.primaryCircuitState());
        assertThrows(AiProviderException.class, () -> orchestrator.recommend(request));
        verify(gemini, times(3)).recommend(any());
        verifyNoInteractions(grok);

        advanceMillis(31_000L);
        reset(gemini);
        when(gemini.isAvailable()).thenReturn(true);
        when(gemini.recommend(any())).thenReturn(
                AiProviderResponse.of(AiProviderId.GEMINI, "Recuperado.", List.of(), 10, 5));
        assertEquals(AiProviderId.GEMINI, orchestrator.recommend(request).provider());
        assertEquals(AiProviderCircuitBreaker.State.CLOSED, orchestrator.primaryCircuitState());
        verifyNoInteractions(grok);
    }

    @Test
    void rejectsFallbackAndNonGeminiPrimaryConfiguration() {
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "gemini", "grok", true, false, 15_000L, 500, 3, 30_000L));
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "gemini", "grok", false, true, 15_000L, 500, 3, 30_000L));
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "grok", "gemini", false, false, 15_000L, 500, 3, 30_000L));
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "openai", "grok", false, false, 15_000L, 500, 3, 30_000L));
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "gemini", "grok", false, false, true, false, 15_000L, 500L, 500, 3, 30_000L));
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "gemini", "grok", false, false, false, true, 15_000L, 500L, 500, 3, 30_000L));
        assertFalse(AiProviderConfiguration.defaults().isFallbackEnabled());
        assertFalse(AiProviderConfiguration.defaults().isGrokEnabled());
    }

    @Test
    void hasAnyAvailableProviderDependsExclusivelyOnGeminiUnderGeminiOnlyPolicy() {
        when(gemini.isAvailable()).thenReturn(false);
        assertFalse(orchestrator.hasAnyAvailableProvider());
        verifyNoInteractions(grok);

        when(gemini.isAvailable()).thenReturn(true);
        assertTrue(orchestrator.hasAnyAvailableProvider());
        verifyNoInteractions(grok);
    }
}
