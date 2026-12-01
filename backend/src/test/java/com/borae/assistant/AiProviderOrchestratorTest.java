package com.borae.assistant;

import com.borae.assistant.AiProviderFailure.AiProviderException;
import com.borae.assistant.AiProviderFailure.FailureType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AiProviderOrchestratorTest {

    private static final UUID PRODUCT_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Mock private AiProvider gemini;
    @Mock private AiProvider grok;

    private AtomicLong clock;
    private AiProviderOrchestrator orchestrator;
    private AiProviderRequest sampleRequest;

    @BeforeEach
    void setUp() {
        clock = new AtomicLong(TimeUnit.MILLISECONDS.toNanos(1_000_000L));
        lenient().when(gemini.id()).thenReturn(AiProviderId.GEMINI);
        lenient().when(grok.id()).thenReturn(AiProviderId.GROK);
        lenient().when(gemini.isAvailable()).thenReturn(true);
        lenient().when(grok.isAvailable()).thenReturn(true);
        orchestrator = new AiProviderOrchestrator(gemini, grok, AiProviderConfiguration.defaults(), clock::get);
        sampleRequest = AiProviderRequest.forCatalog("Quero uma massa leve", "{\"restaurant\":\"Demo\",\"products\":[]}", 500);
    }

    @Test
    void returnsGeminiResponseWhenTheApprovedProviderIsAvailable() {
        AiProviderResponse response = AiProviderResponse.of(
                AiProviderId.GEMINI, "Sugiro o nhoque.",
                List.of(new AiProviderResponse.RecommendationCandidate(PRODUCT_ID, "Leve e artesanal.")),
                120, 40
        );
        when(gemini.recommend(any())).thenReturn(response);

        AiProviderResponse result = orchestrator.recommend(sampleRequest);

        assertEquals(AiProviderId.GEMINI, result.provider());
        assertFalse(result.usedFallbackProvider());
        verify(gemini).recommend(any());
        verifyNoInteractions(grok);
    }

    @Test
    void doesNotCallAnotherProviderWhenGeminiFails() {
        when(gemini.recommend(any())).thenThrow(
                new AiProviderException(AiProviderId.GEMINI, FailureType.HTTP_5XX, 503, "Erro temporário")
        );

        AiProviderException error = assertThrows(AiProviderException.class,
                () -> orchestrator.recommend(sampleRequest));

        assertEquals(AiProviderId.GEMINI, error.getFailure().provider());
        verify(gemini).recommend(any());
        verifyNoInteractions(grok);
    }

    @Test
    void doesNotUseAnotherProviderWhenGeminiIsUnavailable() {
        when(gemini.isAvailable()).thenReturn(false);

        assertFalse(orchestrator.hasAnyAvailableProvider());
        assertThrows(AiProviderException.class, () -> orchestrator.recommend(sampleRequest));

        verify(gemini, never()).recommend(any());
        verifyNoInteractions(grok);
    }

    @Test
    void refusesConfigurationThatAttemptsToEnableUnapprovedFallback() {
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "gemini", "grok", true, false, 15_000L, 500, 3, 30_000L
        ));
    }

    @Test
    void rejectsNonGeminiPrimaryProvider() {
        assertThrows(IllegalStateException.class, () -> new AiProviderConfiguration(
                "grok", "gemini", false, false, 15_000L, 500, 3, 30_000L
        ));
    }
}
