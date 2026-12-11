package com.borae.assistant;

import com.borae.assistant.AiProviderFailure.AiProviderException;
import com.borae.assistant.AiProviderFailure.FailureType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes determinísticos do {@link AiRequestDeadline} e validação real de timeout/cancelamento
 * HTTP contra um servidor local bloqueante (sem chamadas externas).
 */
class AiRequestDeadlineAndCancellationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void capsProviderTimeoutToRemainingGlobalBudgetAndRespectsSmallerIndividualTimeout() {
        AtomicLong nanoClock = new AtomicLong(TimeUnit.MILLISECONDS.toNanos(10_000L));
        AiRequestDeadline deadline = AiRequestDeadline.start(15_000L, 500L, nanoClock::get);

        // Timeout individual menor que o global restante -> respeita o individual
        assertEquals(8_000L, deadline.timeoutForProvider(8_000L));
        assertTrue(deadline.hasOperationalBudget());
        assertFalse(deadline.isExpired());

        // Simula Gemini consumindo 12.000 ms -> restam apenas 3.000 ms para o Grok (mesmo com timeout individual de 8.000 ms)
        nanoClock.addAndGet(TimeUnit.MILLISECONDS.toNanos(12_000L));
        assertEquals(3_000L, deadline.remainingMillis());
        assertEquals(3_000L, deadline.timeoutForProvider(8_000L));
        assertTrue(deadline.hasOperationalBudget());

        // Restam 300 ms (< mínimo operacional de 500 ms) -> não permite fallback
        nanoClock.addAndGet(TimeUnit.MILLISECONDS.toNanos(2_700L));
        assertEquals(300L, deadline.remainingMillis());
        assertFalse(deadline.hasOperationalBudget());
        assertFalse(deadline.isExpired());

        // Deadline expirado -> timeout efetivo = 0
        nanoClock.addAndGet(TimeUnit.MILLISECONDS.toNanos(300L));
        assertTrue(deadline.isExpired());
        assertEquals(0L, deadline.remainingMillis());
        assertEquals(0L, deadline.timeoutForProvider(8_000L));
    }

    @Test
    void monotonicDeadlineHandlesLargeBudgetAndNanoTimeWrapAroundWithoutOverflowOrNegativeValues() {
        // 1. Wrap-around do contador monotônico de 64 bits (de perto de Long.MAX_VALUE para negativo)
        long nearMax = Long.MAX_VALUE - TimeUnit.MILLISECONDS.toNanos(500L);
        AtomicLong wrappingClock = new AtomicLong(nearMax);
        AiRequestDeadline deadline = AiRequestDeadline.start(5_000L, 500L, wrappingClock::get);

        // Avança 1.000 ms cruzando Long.MAX_VALUE -> valor negativo no relógio
        wrappingClock.set(nearMax + TimeUnit.MILLISECONDS.toNanos(1_000L));
        assertTrue(wrappingClock.get() < 0L);
        assertEquals(1_000L, deadline.elapsedMillis());
        assertEquals(4_000L, deadline.remainingMillis());
        assertTrue(deadline.hasOperationalBudget());
        assertFalse(deadline.isExpired());

        // Avança mais 4.500 ms -> expirado, mas remainingMillis nunca fica negativo
        wrappingClock.set(nearMax + TimeUnit.MILLISECONDS.toNanos(5_500L));
        assertTrue(deadline.isExpired());
        assertEquals(0L, deadline.remainingMillis());
        assertEquals(0L, deadline.remainingNanos());
        assertEquals(0L, deadline.timeoutForProvider(8_000L));

        // 2. Orçamento extremamente grande não gera overflow na conversão ms -> ns
        AtomicLong largeBudgetClock = new AtomicLong(1_000L);
        AiRequestDeadline largeDeadline = AiRequestDeadline.start(Long.MAX_VALUE, 500L, largeBudgetClock::get);
        assertFalse(largeDeadline.isExpired());
        assertTrue(largeDeadline.remainingMillis() > 0L);
        assertEquals(8_000L, largeDeadline.timeoutForProvider(8_000L));

        // 3. Relógio sintético andando para trás não gera elapsed negativo nem aumenta orçamento
        AtomicLong regressiveClock = new AtomicLong(5_000_000_000L);
        AiRequestDeadline safeDeadline = AiRequestDeadline.start(2_000L, 500L, regressiveClock::get);
        regressiveClock.addAndGet(-TimeUnit.MILLISECONDS.toNanos(500L));
        assertEquals(0L, safeDeadline.elapsedMillis());
        assertEquals(2_000L, safeDeadline.remainingMillis());
    }

    @Test
    void expiredDeadlinePreventsHttpExecutionInBothAdapters() {
        AtomicLong nanoClock = new AtomicLong(TimeUnit.MILLISECONDS.toNanos(1_000L));
        AiRequestDeadline expired = AiRequestDeadline.start(1_000L, 500L, nanoClock::get);
        nanoClock.addAndGet(TimeUnit.MILLISECONDS.toNanos(1_500L));

        GeminiFlashLiteProvider gemini = new GeminiFlashLiteProvider(
                RestClient.builder(), "http://127.0.0.1:1", objectMapper,
                "test-key", "gemini-2.5-flash-lite", true, true, 8_000L, 500
        );
        GrokAiProvider grok = new GrokAiProvider(
                RestClient.builder(), "http://127.0.0.1:1", objectMapper,
                "test-key", "grok-4.3", "none", true, true, 8_000L, 500
        );

        AiProviderRequest req = AiProviderRequest.forCatalog("Quero massa", "{}", 500).withDeadline(expired);

        AiProviderException geminiEx = assertThrows(AiProviderException.class, () -> gemini.recommend(req));
        assertEquals(FailureType.TIMEOUT, geminiEx.getFailure().type());
        assertFalse(geminiEx.getFailure().attemptExecuted());
        assertTrue(geminiEx.getAttemptUsages().isEmpty());

        AiProviderException grokEx = assertThrows(AiProviderException.class, () -> grok.recommend(req));
        assertEquals(FailureType.TIMEOUT, grokEx.getFailure().type());
        assertFalse(grokEx.getFailure().attemptExecuted());
        assertTrue(grokEx.getAttemptUsages().isEmpty());
    }

    @Test
    void realGeminiHttpFailureDoesNotInvokeUnapprovedFallbackProvider() throws Exception {
        AtomicInteger grokCalls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/v1beta/models/gemini-2.5-flash-lite:generateContent", exchange -> {
                byte[] body = "{\"error\":\"unavailable\"}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(503, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.createContext("/v1/responses", exchange -> {
                grokCalls.incrementAndGet();
                exchange.close();
            });
            server.start();

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            GeminiFlashLiteProvider gemini = GeminiFlashLiteProvider.withDeadlineAwareHttpClient(
                    baseUrl, objectMapper, "synthetic-gemini-key", "gemini-2.5-flash-lite",
                    true, true, 8_000L, 500
            );
            GrokAiProvider grok = GrokAiProvider.withDeadlineAwareHttpClient(
                    baseUrl, objectMapper, "synthetic-grok-key", "grok-4.3",
                    true, true, 8_000L, 500
            );

            AiProviderConfiguration config = new AiProviderConfiguration(
                    "gemini", "grok", false, false, 1_500L, 100L, 500, 3, 30_000L
            );
            AiProviderOrchestrator orchestrator = new AiProviderOrchestrator(gemini, grok, config);
            AiProviderRequest request = AiProviderRequest.forCatalog("Sugestão?", "{}", 500);

            long startNs = System.nanoTime();
            AiProviderException exception = assertThrows(AiProviderException.class,
                    () -> orchestrator.recommend(request));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

            assertEquals(AiProviderId.GEMINI, exception.getFailure().provider());
            assertEquals(FailureType.HTTP_5XX, exception.getFailure().type());
            assertEquals(0, grokCalls.get());
            assertEquals(1, exception.getAttemptUsages().size());
            assertEquals(AiProviderId.GEMINI, exception.getAttemptUsages().getFirst().provider());
            assertFalse(exception.getAttemptUsages().getFirst().usageKnown());
            assertTrue(elapsedMs < 3_500L, "A falha do Gemini deve retornar sem aguardar um provedor externo.");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void realGeminiHttpCallRespectsEffectiveGlobalDeadlineAndCancelsSlowUpstream() throws Exception {
        CountDownLatch releaseServer = new CountDownLatch(1);
        AtomicInteger geminiCalls = new AtomicInteger(0);
        AtomicInteger grokCalls = new AtomicInteger(0);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/v1beta/models/gemini-2.5-flash-lite:generateContent", exchange -> {
                geminiCalls.incrementAndGet();
                try {
                    releaseServer.await(8, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    exchange.close();
                }
            });
            server.createContext("/v1/responses", exchange -> {
                grokCalls.incrementAndGet();
                exchange.close();
            });
            server.start();

            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            GeminiFlashLiteProvider gemini = GeminiFlashLiteProvider.withDeadlineAwareHttpClient(
                    baseUrl, objectMapper, "synthetic-gemini-key", "gemini-2.5-flash-lite",
                    true, true, 8_000L, 500
            );
            GrokAiProvider grok = GrokAiProvider.withDeadlineAwareHttpClient(
                    baseUrl, objectMapper, "synthetic-grok-key", "grok-4.3",
                    true, true, 8_000L, 500
            );
            AiProviderConfiguration config = new AiProviderConfiguration(
                    "gemini", "grok", false, false, 1_500L, 100L, 500, 3, 30_000L
            );
            AiProviderOrchestrator orchestrator = new AiProviderOrchestrator(gemini, grok, config);
            AiRequestDeadline tightDeadline = AiRequestDeadline.start(900L, 100L, System::nanoTime);
            AiProviderRequest request = AiProviderRequest.forCatalog("Sugestão?", "{}", 500)
                    .withDeadline(tightDeadline);

            long startNs = System.nanoTime();
            AiProviderException exception = assertThrows(AiProviderException.class,
                    () -> orchestrator.recommend(request));
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);

            assertEquals(AiProviderId.GEMINI, exception.getFailure().provider());
            assertEquals(FailureType.TIMEOUT, exception.getFailure().type());
            assertEquals(1, geminiCalls.get());
            assertEquals(0, grokCalls.get());
            assertEquals(1, exception.getAttemptUsages().size());
            assertEquals(AiProviderId.GEMINI, exception.getAttemptUsages().getFirst().provider());
            assertFalse(exception.getAttemptUsages().getFirst().usageKnown());
            assertTrue(elapsedMs < 3_500L,
                    "Esperado cancelamento real próximo ao deadline global de 900ms, mas levou " + elapsedMs + "ms");
        } finally {
            releaseServer.countDown();
            server.stop(0);
        }
    }
}
