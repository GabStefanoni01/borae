package com.borae.assistant;

import com.borae.assistant.AiProviderFailure.AiProviderException;
import com.borae.assistant.AiProviderFailure.FailureType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.function.LongSupplier;

/**
 * Orquestrador do Assistente Gastronômico e do Copiloto do Dashboard sob a política
 * <strong>Gemini-only</strong>.
 *
 * <p>Mantém a abstração de provedores para evolução futura controlada, mas executa exclusivamente o
 * provedor principal {@link AiProviderId#GEMINI} com {@link AiRequestDeadline} monotônico
 * ({@link System#nanoTime()}), circuit breaker dedicado e rastreamento fiel de tentativas com e sem
 * metadados de uso. Nenhum fallback externo (como Grok/xAI) é acionado nesta fase.</p>
 */
@Service
public class AiProviderOrchestrator {

    private static final Logger LOG = LoggerFactory.getLogger(AiProviderOrchestrator.class);

    private final AiProvider primaryProvider;
    @SuppressWarnings("unused")
    private final AiProvider fallbackProvider;
    private final AiProviderConfiguration configuration;
    private final AiProviderCircuitBreaker primaryBreaker;
    private final AiProviderCircuitBreaker fallbackBreaker;
    private final LongSupplier nanoClock;

    @Autowired
    public AiProviderOrchestrator(
            GeminiFlashLiteProvider geminiProvider,
            GrokAiProvider grokProvider,
            AiProviderConfiguration configuration
    ) {
        this(geminiProvider, grokProvider, configuration, System::nanoTime);
    }

    AiProviderOrchestrator(
            AiProvider primaryProvider,
            AiProvider fallbackProvider,
            AiProviderConfiguration configuration,
            LongSupplier nanoClock
    ) {
        if (primaryProvider == null || (primaryProvider.id() != null && primaryProvider.id() != AiProviderId.GEMINI)) {
            throw new IllegalArgumentException("O provedor principal do orquestrador deve ser o Gemini.");
        }
        this.primaryProvider = primaryProvider;
        this.fallbackProvider = fallbackProvider;
        this.configuration = configuration == null ? AiProviderConfiguration.defaults() : configuration;
        this.nanoClock = nanoClock == null ? System::nanoTime : nanoClock;
        this.primaryBreaker = new AiProviderCircuitBreaker(
                AiProviderId.GEMINI,
                this.configuration.circuitBreakerFailureThreshold(),
                this.configuration.circuitBreakerOpenDurationMs(),
                this.nanoClock
        );
        this.fallbackBreaker = new AiProviderCircuitBreaker(
                AiProviderId.GROK,
                this.configuration.circuitBreakerFailureThreshold(),
                this.configuration.circuitBreakerOpenDurationMs(),
                this.nanoClock
        );
    }

    /** Política Gemini-only: somente o Gemini é considerado disponível nesta fase. */
    public boolean hasAnyAvailableProvider() {
        return primaryProvider.isAvailable();
    }

    /** Inicia um deadline monotônico global cobrindo processamento local e chamada externa. */
    public AiRequestDeadline startDeadline() {
        return AiRequestDeadline.start(
                configuration.totalTimeoutMs(),
                configuration.minFallbackBudgetMs(),
                nanoClock
        );
    }

    public int maxOutputTokens() {
        return configuration.maxOutputTokens();
    }

    public AiProviderCircuitBreaker.State primaryCircuitState() {
        return primaryBreaker.state();
    }

    public AiProviderCircuitBreaker.State fallbackCircuitState() {
        return fallbackBreaker.state();
    }

    public void resetCircuitBreakers() {
        primaryBreaker.reset();
        fallbackBreaker.reset();
    }

    /**
     * Executa a solicitação exclusivamente no Gemini sob o deadline monotônico global
     * e o circuit breaker dedicado. Nenhum fallback externo é executado nesta fase.
     */
    public AiProviderResponse recommend(AiProviderRequest request) {
        AiRequestDeadline deadline = request.deadline() != null
                ? request.deadline()
                : startDeadline();

        if (deadline.isExpired()) {
            throw AiProviderException.skipped(AiProviderId.GEMINI, FailureType.TIMEOUT,
                    "Orçamento global de tempo expirado antes da chamada de IA.");
        }

        AiProviderRequest scopedRequest = request.withDeadline(deadline);

        if (!primaryProvider.isAvailable()) {
            throw AiProviderException.skipped(
                    AiProviderId.GEMINI, FailureType.SERVICE_UNAVAILABLE,
                    "Provedor principal Gemini indisponível ou desabilitado."
            );
        }
        if (!primaryBreaker.allowRequest()) {
            LOG.warn("AI provider {} skipped: circuit breaker OPEN", AiProviderId.GEMINI.key());
            throw AiProviderException.skipped(
                    AiProviderId.GEMINI, FailureType.SERVICE_UNAVAILABLE,
                    "Circuit breaker do provedor principal Gemini aberto."
            );
        }

        try {
            AiProviderResponse response = primaryProvider.recommend(scopedRequest);
            primaryBreaker.recordSuccess();
            return response;
        } catch (AiProviderException exception) {
            AiProviderFailure primaryFailure = exception.getFailure();
            primaryBreaker.recordFailure(primaryFailure.type());
            logFailure(primaryFailure);
            throw exception;
        }
    }

    private static void logFailure(AiProviderFailure failure) {
        if (failure.type() == FailureType.AUTH_OR_CONFIG_ERROR) {
            LOG.error("AI operational alert: provider={} type={} httpStatus={}",
                    failure.provider().key(), failure.type().name(), failure.httpStatus());
        } else {
            LOG.warn("AI provider failure: provider={} type={} httpStatus={}",
                    failure.provider().key(), failure.type().name(), failure.httpStatus());
        }
    }
}
