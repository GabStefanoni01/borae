# Arquitetura de Provedores de IA — Política Gemini-only (Grok/Fallback Desabilitados)

**Status:** política **Gemini-only** consolidada na COPY 05 (`AiProviderConfiguration` e `AiProviderOrchestrator` rejeitam fallback e Grok na inicialização).  
**Ativação operacional:** `GEMINI_ENABLED=false` e `GEMINI_DATA_PROCESSING_APPROVED=false` por padrão; ativação em staging/produção depende de aprovação humana, termos do Google AI e credenciais configuradas fora do repositório.  
**Política vigente nesta fase:** `PROVEDOR ÚNICO — GEMINI FLASH-LITE` → `Contingência segura do backend (AI_UNAVAILABLE / HTTP 503)`.  
**Grok / xAI:** adaptador preservado apenas como abstração arquitetural inativa; **não é utilizado, não exige credenciais e falha na inicialização caso `GROK_ENABLED=true`, `GROK_DATA_PROCESSING_APPROVED=true`, `AI_FALLBACK_ENABLED=true` ou `AI_FALLBACK_ON_AUTH_OR_CONFIG_ERROR=true`**.

---

## 1. Arquitetura de provedores (Política Gemini-only)

O módulo `com.borae.assistant` mantém o domínio isolado dos protocolos proprietários por meio de abstrações enxutas, operando **exclusivamente com Gemini** nesta fase:

| Componente | Responsabilidade |
| --- | --- |
| `AiProvider` | Interface comum (`id()`, `isAvailable()`, `recommend(AiProviderRequest)`). |
| `AiProviderId` | Enum determinístico dos provedores suportados (`GEMINI` ativo; `GROK` reservado/inativo). |
| `AiRequestDeadline` | Deadline monotônico compartilhado por solicitação baseado em `System.nanoTime()` (`remainingMillis()`, `remainingNanos()`, `isExpired()`, `hasOperationalBudget()`, `timeoutForProvider(...)`), imune a ajustes de relógio de parede (NTP/DST) e protegido contra overflow/wrap-around. |
| `DeadlineAwareClientHttpRequestFactory` | Compartilha um único `java.net.http.HttpClient` por adaptador (sem explosão de threads/pools) e aplica o timeout efetivo por requisição com cancelamento real do stream HTTP. |
| `AiProviderRequest` | Contrato único de entrada (`systemInstruction`, `userMessage`, `catalogJson` <= 4.000 chars, `maxOutputTokens`, `deadline`). |
| `AiProviderResponse` | Contrato normalizado de saída (`provider`, `answer`, `recommendations[]`, `inputTokens`, `outputTokens`, `usedFallbackProvider`, `primaryFailureCode`, `attempts[]`). |
| `AiProviderFailure` / `AiProviderException` | Classificação tipada de falhas com distinção explícita entre tentativa executada com uso conhecido (`usageKnown=true`), tentativa executada sem metadados de uso (`usageKnown=false`) e tentativa não executada/pulada (`attemptExecuted=false`), sempre com mensagens sanitizadas. |
| `GeminiFlashLiteProvider` | **Único adaptador ativo:** Google Gemini REST `POST /v1beta/models/{model}:generateContent` com cabeçalho `x-goog-api-key`. |
| `GrokAiProvider` | Adaptador preservado apenas como abstração arquitetural **inativa** (proibido na inicialização quando `GROK_ENABLED=true` ou `GROK_DATA_PROCESSING_APPROVED=true`; nunca chamado em runtime). |
| `AiProviderCircuitBreaker` | Circuit breaker monotônico (`CLOSED` → `OPEN` → `HALF_OPEN`) para o Gemini baseado em `System.nanoTime()`. |
| `AiProviderConfiguration` | Impõe a política Gemini-only no startup (`fail-fast` se `AI_PRIMARY_PROVIDER != gemini`, `AI_FALLBACK_ENABLED=true`, `AI_FALLBACK_ON_AUTH_OR_CONFIG_ERROR=true`, `GROK_ENABLED=true` ou `GROK_DATA_PROCESSING_APPROVED=true`) e centraliza deadline global e circuit breaker. |
| `AiProviderOrchestrator` | Executa exclusivamente o `GeminiFlashLiteProvider` sem qualquer caminho de fallback externo. |
| `GastronomicAssistantService` / `DashboardAssistantController` | Montam o contexto minimizado e autorizado, bloqueiam chamadas simultâneas duplicadas (`HTTP 429` + `Retry-After`), gerenciam cotas/rate limits e centralizam toda validação final de negócio e segurança. |

```text
Painel do Restaurante (OWNER/MANAGER) ou Canal de Assistente
  └─ DashboardAssistantController / GastronomicAssistantService
       (autorização multi-tenant, rate limit por minuto, in-flight guard 429, contexto minimizado, cota diária 100/dia)
       └─ AiProviderOrchestrator [Política Gemini-only | AiRequestDeadline global: AI_TOTAL_TIMEOUT_MS]
            └─ [Provedor Único] GeminiFlashLiteProvider (timeout efetivo = min(GEMINI_TIMEOUT_MS, restante))
                 ├─ Sucesso ─────────────────────────────► Validação centralizada ──► HTTP 200
                 ├─ SAFETY_REFUSAL / INVALID_REQUEST ────► Recusa segura (sem retry/fallback)
                 ├─ AUTH_OR_CONFIG_ERROR ────────────────► Alerta sanitizado + Contingência segura (HTTP 503)
                 ├─ Falha técnica / timeout / circuit ───► Contingência segura (AI_UNAVAILABLE / HTTP 503)
                 └─ Gemini desabilitado/não aprovado ────► Contingência segura (AI_UNAVAILABLE / HTTP 503, sem consumir cota)
```

### Configurações proibidas (falha determinística no startup)

A inicialização do backend falha imediatamente (`IllegalStateException` / `IllegalArgumentException`) se qualquer uma das configurações abaixo for detectada:

- `AI_PRIMARY_PROVIDER` diferente de `gemini` (inclusive `grok` ou valores desconhecidos);
- `AI_FALLBACK_ENABLED=true`;
- `AI_FALLBACK_ON_AUTH_OR_CONFIG_ERROR=true`;
- `GROK_ENABLED=true`;
- `GROK_DATA_PROCESSING_APPROVED=true`.

A ausência de `GROK_API_KEY` ou demais propriedades Grok **não** impede a inicialização.

---

## 2. Deadline global monotônico e timeout individual

- No início de cada solicitação em `AiProviderOrchestrator.recommend(...)`, cria-se um `AiRequestDeadline` monotônico baseado em **`System.nanoTime()`** (nunca `System.currentTimeMillis()`, evitando distorções por NTP, horário de verão ou saltos de relógio do SO), com orçamento `AI_TOTAL_TIMEOUT_MS` (padrão `15000 ms`).
- O cálculo de tempo decorrido usa subtração segura de diferenças (`nanoClock.getAsLong() - startedAtNanos`) com proteção contra overflow na conversão de milissegundos para nanossegundos e clamping não negativo (`remainingMillis() >= 0`).
- O `AiProviderCircuitBreaker` também utiliza relógio monotônico (`System.nanoTime()`) para a janela `AI_CIRCUIT_BREAKER_OPEN_DURATION_MS`.
- O `AiRequestDeadline` é propagado em `AiProviderRequest` para o `GeminiFlashLiteProvider`.
- Antes da chamada HTTP:
  - Se `deadline.isExpired()` for `true`, a chamada é abortada imediatamente com `AiProviderException.skipped(..., FailureType.TIMEOUT)` sem abrir conexão e sem registrar tentativa executada.
  - O timeout efetivo é calculado por `deadline.timeoutForProvider(providerTimeoutMs) = min(providerTimeoutMs, remainingMillis())`.
  - Mesmo se o Gemini falhar ou expirar, nenhum provedor secundário é acionado na política Gemini-only.

---

## 3. Comportamento de timeout e cancelamento HTTP

- Cada adaptador compartilha uma única instância de `java.net.http.HttpClient` encapsulada por `DeadlineAwareClientHttpRequestFactory` (sem criar pools ou threads ilimitadas por requisição).
- Em cada chamada, `DeadlineAwareClientHttpRequestFactory.executeWithTimeout(effectiveTimeoutMs, ...)` aplica `readTimeout = Duration.ofMillis(effectiveTimeoutMs)` em um `JdkClientHttpRequestFactory` delegado sobre o `HttpClient` compartilhado.
- No Spring Framework 6.2 / Java 21, isso configura tanto o timeout nativo do `java.net.http.HttpRequest` quanto o `CompletableFuture.get(timeout)` com `future.cancel(true)` no expirar do prazo, cancelando efetivamente o stream HTTP/1.1 ou HTTP/2 subjacente e liberando recursos sem deixar tarefas zumbis em execução.
- Tolerância técnica esperada: pequena margem de agendamento de SO/rede ao redor do deadline; nenhum loop de retry é executado após cancelamento ou timeout.

---

## 4. Adaptador Grok (inativo — abstração arquitetural preservada)

> **Importante:** na política **Gemini-only** vigente, o `GrokAiProvider` está **inativo** e nunca é chamado em runtime. A documentação abaixo descreve apenas a abstração preservada no código para eventual avaliação futura (que exigiria mudança explícita de política e aprovação humana).

Auditoria realizada contra a documentação oficial da xAI (`https://docs.x.ai/`, `https://docs.x.ai/docs/models` e `https://docs.x.ai/docs/guides/structured-outputs`):

- **API adotada:** **Responses API** (`POST {baseUrl}/v1/responses`), interface oficialmente recomendada pela xAI para novas integrações (substituindo o endpoint legado `/v1/chat/completions`).
- **Autenticação:** cabeçalho HTTP `Authorization: Bearer <GROK_API_KEY>` (nunca na URL, logs ou respostas).
- **Structured Outputs:** enviados via `text.format` com `type: "json_schema"`, `name: "gastronomic_recommendation"`, `strict: true` e `additionalProperties: false`.
- **Esforço de raciocínio explícito (`GROK_REASONING_EFFORT`):** enviado em toda requisição via `"reasoning": { "effort": "<valor>" }`, com padrão **`none`** (priorizando latência e custo previsíveis) e opção **`low`** aceita explicitamente. Valores fora do conjunto `{none, low}` falham na inicialização (`IllegalArgumentException`, fail-closed).
- **Instruções e limites:** `instructions` (instrução de sistema), `input` (prompt delimitado do catálogo), `max_output_tokens` (padrão `500`), `temperature: 0.3`. Sem ferramentas externas nem function calling.
- **Validação estrita do `status` da Responses API (antes do parsing):**
  - Recusas de segurança (`incomplete_details.reason == "content_filter"` ou parte `type="refusal"`) são classificadas prioritariamente como `SAFETY_REFUSAL` (nunca geram fallback nem abrem circuit breaker), preservando metadados de uso.
  - Apenas **`status == "completed"`** é aceito para parsing do JSON estruturado.
  - `status == "incomplete"` (ex.: truncamento por `max_output_tokens`) é rejeitado imediatamente como `MALFORMED_RESPONSE` **sem tentar interpretar JSON parcial**, preservando `usage` (inclusive `reasoning_tokens`).
  - `status` ausente ou desconhecido (ex.: `in_progress`, `queued`) é rejeitado com segurança como `MALFORMED_RESPONSE`, e `status == "failed"` como `SERVICE_UNAVAILABLE`, preservando `usage` quando disponível.
- **Parsing normalizado:** após confirmar `status == "completed"`, lê `output[].content[]` (`type="output_text"` -> `text`, com fallback para `output_text`) e extrai `usage.input_tokens`, `usage.output_tokens` e `usage.output_tokens_details.reasoning_tokens` (ou `completion_tokens_details.reasoning_tokens`).

---

## 5. Modelo Grok selecionado e justificativa

- **Modelo padrão configurável (`GROK_MODEL`):** **`grok-4.3`** (100% substituível por variável de ambiente sem recompilação).
- **Justificativa técnica e econômica (referência `docs.x.ai`, 24/11/2026):**
  - `grok-4-fast` / `grok-4-1-fast` foram descontinuados pela xAI e redirecionados à linha geral atual (`grok-4.3`).
  - `grok-3-mini` pertence à geração anterior.
  - `grok-4.7` (flagship) tem custo significativamente superior (\$2,00/1M input e \$6,00/1M output) para uma tarefa de recomendação curta sobre catálogo JSON limitado.
  - `grok-4.3` é o tier ativo intermediário/econômico da xAI (contexto 1M, suporte nativo à Responses API, `store: false` e Structured Outputs `json_schema` com \$1,25/1M input e \$2,50/1M output na data de referência), adequado para atuar exclusivamente como contingência secundária do Gemini Flash-Lite.

---

## 6. Política de privacidade, minimização de contexto e não persistência (D-11)

- **Minimização de contexto enviado ao Gemini:** o backend envia apenas informações estritamente necessárias à recomendação e gestão do cardápio — nome do restaurante, descrição pública, categoria gastronômica, status de publicação, cardápios/categorias/produtos/ingredientes/adicionais e horários de funcionamento. Endereço, telefone, WhatsApp, Instagram, website, dados de usuários ou vínculos de equipe **não são enviados** ao provedor de IA.
- **No provedor Gemini (Google):** endpoint `generateContent` stateless, sem histórico persistido no provedor.
- **No adaptador Grok (inativo):** caso venha a ser reavaliado em fase futura, envia explicitamente `"store": false` na Responses API para aderência à Decisão **D-11**.
- **No Boraê (PostgreSQL, frontend e logs):** nenhuma conversa, prompt ou resposta completa é gravada em banco, `localStorage`, `sessionStorage` ou logs. `SecurityAuditLogger` redige `bearer`, `token`, `secret`, `api_key`, `x-goog-api-key`, `password` e `BORA_ASSISTANT_SESSION`.

---

## 7. Métricas e cálculo de custos por provedor

Todas as métricas reaproveitam a tabela existente `assistant_daily_metrics` (`metric_key VARCHAR(40)`, retenção de 180 dias, sem necessidade de nova migration):

| Métrica | Significado |
| --- | --- |
| `PROVIDER_GEMINI_SUCCESS` / `PROVIDER_GROK_SUCCESS` | Interações respondidas com sucesso por cada provedor. |
| `PROVIDER_FALLBACK_TO_GROK` | Quantidade de interações atendidas via contingência Grok. |
| `PROVIDER_SAFETY_REFUSALS` | Recusas de segurança (sem acionar fallback). |
| `PROVIDER_GEMINI_INPUT_TOKENS` / `PROVIDER_GEMINI_OUTPUT_TOKENS` | Tokens de entrada e saída contabilizados no Gemini (somente quando `usageKnown=true`). |
| `PROVIDER_GROK_INPUT_TOKENS` / `PROVIDER_GROK_OUTPUT_TOKENS` / `PROVIDER_GROK_REASONING_TOKENS` | Tokens de entrada, saída e raciocínio (`reasoning_tokens`, quando informados) contabilizados no Grok. |
| `PROVIDER_GEMINI_USAGE_UNKNOWN` / `PROVIDER_GROK_USAGE_UNKNOWN` | Tentativas efetivamente executadas em que o provedor não retornou metadados de uso (ex.: HTTP 503, timeout ou falha de rede). |
| `PROVIDER_GEMINI_COST_MICRO_USD` / `PROVIDER_GROK_COST_MICRO_USD` | Custo estimado em micro-USD (`10^-6 USD`) usando exclusivamente a tarifa do respectivo provedor. |
| `PROVIDER_GEMINI_COST_UNAVAILABLE` / `PROVIDER_GROK_COST_UNAVAILABLE` / `ESTIMATED_COST_UNAVAILABLE` | Marcadores registrados quando a tentativa executada não trouxe metadados de uso (`usageKnown=false`) ou quando falta tarifa configurada para o provedor. |
| `INPUT_TOKENS` / `OUTPUT_TOKENS` / `ESTIMATED_COST_MICRO_USD` | Totais agregados diários do restaurante. |

**Regras de cálculo e limites conhecidos de observabilidade:**
1. O domínio distingue explicitamente **três estados** para cada provedor:
   - **Tentativa executada com uso conhecido (`attemptExecuted=true, usageKnown=true`):** contabiliza tokens reais (inclusive se o consumo informado pelo provedor for `0`) e calcula custo com a tarifa do respectivo provedor.
   - **Tentativa executada sem metadados de uso (`attemptExecuted=true, usageKnown=false`):** preservada em `AiProviderResponse.attempts()` e `AiProviderException.getAttemptUsages()` (ex.: Gemini retornou HTTP 503 ou timeout e o Grok respondeu em fallback). Incrementa `PROVIDER_<ID>_USAGE_UNKNOWN`, `PROVIDER_<ID>_COST_UNAVAILABLE` e `ESTIMATED_COST_UNAVAILABLE`, **sem inventar tokens** e **sem mascarar como custo zero**.
   - **Tentativa não executada (`attemptExecuted=false`):** quando o provedor estava desabilitado, com circuit breaker `OPEN` ou com deadline já expirado antes da chamada HTTP, não é adicionada como tentativa executada nem polui `USAGE_UNKNOWN`/`COST_UNAVAILABLE`.
2. Em um fallback onde o Gemini falhou após ser chamado e o Grok respondeu, **ambas** as tentativas executadas são preservadas e contabilizadas isoladamente no seu provedor (com uso conhecido ou marcado como desconhecido/indisponível).
3. **Nunca** se substitui uma tarifa ausente pela tarifa de outro provedor.
4. **Limitação conhecida:** quando um provedor falha sem devolver `usage` (ex.: erro de transporte, timeout ou HTTP 5xx), o backend não consegue determinar o custo exato faturado no fornecedor; por isso a tentativa fica explicitamente sinalizada em `PROVIDER_*_USAGE_UNKNOWN` e `*_COST_UNAVAILABLE` para conciliação com o billing oficial do fornecedor.

---

## 8. Tarifas configuráveis e fontes oficiais

As tarifas **não são presumidas como permanentes** e vêm configuradas como `-1` (indisponível) por padrão até parametrização operacional explícita:

- **Unidade:** dólares americanos (**USD**) por **1.000.000 (1M) de tokens**; persistência interna em **micro-USD** (`1 micro-USD = US$ 0,000001`).
- **Propriedades / variáveis:**
  - `GEMINI_INPUT_PRICE_PER_MILLION_USD` (`app.assistant.gemini.input-price-per-million-usd`)
  - `GEMINI_OUTPUT_PRICE_PER_MILLION_USD` (`app.assistant.gemini.output-price-per-million-usd`)
  - `GROK_INPUT_PRICE_PER_MILLION_USD` (`app.assistant.grok.input-price-per-million-usd`)
  - `GROK_OUTPUT_PRICE_PER_MILLION_USD` (`app.assistant.grok.output-price-per-million-usd`)
- **Referências oficiais (data de consulta: 24/11/2026 — confirmar novamente antes da ativação em produção):**
  - Google Gemini API Pricing: `https://ai.google.dev/gemini-api/docs/pricing` (referência `gemini-2.5-flash-lite`: \$0,10/1M input, \$0,40/1M output).
  - xAI Models & Pricing: `https://docs.x.ai/docs/models` (referência `grok-4.3` contexto padrão < 200k: \$1,25/1M input, \$2,50/1M output; endpoint regional US aplica multiplicador 1,1x).
- **Como atualizar:** alterar exclusivamente as variáveis de ambiente correspondentes no serviço `borae-api` (sem alteração de código) sempre que o fornecedor ajustar preços ou quando o modelo configurado mudar.

---

## 9. Política de tratamento de falhas (Gemini-only, sem fallback externo)

Na política **Gemini-only**, nenhum erro aciona provedor secundário. Todas as falhas do Gemini resultam em tratamento controlado no backend sem vazar detalhes internos:

| Situação do Gemini | `FailureType` | Comportamento padrão (Gemini-only) | Circuit Breaker |
| --- | --- | --- | --- |
| Resposta válida | — | Retorna resposta validada do Gemini | Fecha (`CLOSED`) |
| Timeout | `TIMEOUT` | Cancela stream HTTP e retorna contingência segura (`AI_UNAVAILABLE` / HTTP 503). **Sem fallback externo.** | Incrementa |
| Erro HTTP 5xx | `HTTP_5XX` | Retorna contingência segura (`AI_UNAVAILABLE` / HTTP 503). **Sem fallback externo.** | Incrementa |
| HTTP 429 | `RATE_LIMITED` | Retorna contingência segura (`AI_UNAVAILABLE` / HTTP 503). **Sem fallback externo.** | Incrementa |
| Indisponibilidade / rede / circuit aberto | `SERVICE_UNAVAILABLE` | Retorna contingência segura (`AI_UNAVAILABLE` / HTTP 503). **Sem fallback externo.** | Incrementa |
| Resposta vazia ou JSON inválido | `MALFORMED_RESPONSE` | Registra falha técnica/tokens e retorna contingência segura (`AI_UNAVAILABLE` / HTTP 503). **Sem fallback externo.** | Incrementa |
| HTTP 401 / 403 / 400 / 404 (autenticação ou configuração) | `AUTH_OR_CONFIG_ERROR` | Emite alerta `ERROR` sanitizado e retorna `AI_UNAVAILABLE` (HTTP 503) sem detalhes internos. **Sem fallback externo.** | Incrementa |
| Recusa de segurança (`SAFETY`, `PROHIBITED_CONTENT`, `content_filter`, `refusal`) | `SAFETY_REFUSAL` | Retorna recusa cordial. **Sem retry ou fallback.** | Não abre |
| Solicitação inválida do usuário | `INVALID_USER_REQUEST` | Rejeita com validação segura. **Sem retry ou fallback.** | Não abre |
| Produto inexistente/indisponível/outro restaurante | Regra de negócio | Backend descarta IDs inválidos antes de responder. **Sem retry ou fallback.** | Não abre |

---

## 10. Quotas, rate limits, circuit breaker e proteção contra duplicidade (limitações de instância)

- **Cotas e rate limits (distribuídos via PostgreSQL):**
  - Cota diária compartilhada por restaurante: `100` interações/dia (`assistant_daily_quota`, reset diário em `America/Sao_Paulo`, sem duplicação em chamadas simultâneas e sem consumo por `GET /metrics`).
  - Rate limit do dashboard (`security_rate_limit`, independente do limite legado do assistente público): `20 req/min` em `/interactions`, `60 req/min` em `/metrics` e `30 req/min` em `/actions/**`, retornando `HTTP 429` com header `Retry-After`.
- **Circuit breaker:** o `AiProviderCircuitBreaker` do Gemini (`AI_CIRCUIT_BREAKER_FAILURE_THRESHOLD=3`, `AI_CIRCUIT_BREAKER_OPEN_DURATION_MS=30000`, baseado em relógio monotônico `System.nanoTime()`) isola falhas técnicas repetidas sem acionar outro provedor e entra em `HALF_OPEN` após `30s` para sondar recuperação.
- **Proteção contra chamadas simultâneas:** tanto `GastronomicAssistantService` (chave `quotaKey:restaurantId`) quanto `DashboardAssistantController` (chave `userId:restaurantId`) bloqueiam chamadas simultâneas duplicadas com `HTTP 429` (`CONCURRENT_REQUEST_IN_PROGRESS` + header `Retry-After: 2`), sem consumir cota diária.
- **Limitação conhecida de concorrência/escalabilidade:** tanto o circuit breaker quanto a trava `inFlightKeys` (`ConcurrentHashMap`) operam **localmente em cada instância da JVM** (não são coordenados entre múltiplas réplicas). Enquanto o MVP opera em instância única no Render, a proteção é efetiva; caso o backend passe a escalar horizontalmente para múltiplas instâncias, o lock de deduplicação simultânea deverá migrar para coordenação distribuída (lock com TTL curto em PostgreSQL ou Redis). Já a cota diária (`assistant_daily_quota`) e o rate limit por minuto (`security_rate_limit`) já utilizam persistência compartilhada no PostgreSQL.

---

## 11. Matriz de variáveis de configuração (sem credenciais)

| Grupo | Variável | Padrão | Finalidade |
| --- | --- | --- | --- |
| Orquestração | `AI_PRIMARY_PROVIDER` | `gemini` | Provedor único permitido (`gemini`; qualquer outro valor falha no startup). |
| Orquestração | `AI_FALLBACK_PROVIDER` | `grok` | Identificador reservado de abstração (**inativo nesta fase**). |
| Orquestração | `AI_FALLBACK_ENABLED` | **`false`** | Obrigatório `false` na política Gemini-only (qualquer tentativa de `true` falha no startup). |
| Orquestração | `AI_FALLBACK_ON_AUTH_OR_CONFIG_ERROR` | **`false`** | Obrigatório `false` na política Gemini-only (qualquer tentativa de `true` falha no startup). |
| Orquestração | `AI_TOTAL_TIMEOUT_MS` | `15000` | Deadline global absoluto por solicitação (ms). |
| Orquestração | `AI_MIN_FALLBACK_BUDGET_MS` | `500` | Propriedade reservada da abstração (**inativa** enquanto fallback estiver desabilitado). |
| Orquestração | `AI_CIRCUIT_BREAKER_FAILURE_THRESHOLD` | `3` | Falhas consecutivas para abrir circuito do Gemini. |
| Orquestração | `AI_CIRCUIT_BREAKER_OPEN_DURATION_MS` | `30000` | Janela de abertura do circuito do Gemini (ms). |
| Gemini | `GEMINI_ENABLED` | `false` | Liga/desliga Gemini (kill switch). |
| Gemini | `GEMINI_DATA_PROCESSING_APPROVED` | `false` | Trava de aprovação de termos do Google AI. |
| Gemini | `GEMINI_API_KEY` | *(vazio)* | Secret exclusivo do backend (não versionado no Git). |
| Gemini | `GEMINI_MODEL` | `gemini-2.5-flash-lite` | Modelo Gemini configurável. |
| Gemini | `GEMINI_TIMEOUT_MS` / `GEMINI_TIMEOUT_SECONDS` | `0` / `12` | Timeout individual do Gemini (`GEMINI_TIMEOUT_MS` prevalece quando > 0). |
| Gemini | `GEMINI_MAX_OUTPUT_TOKENS` | `500` | Limite de saída em tokens. |
| Gemini | `GEMINI_INPUT_PRICE_PER_MILLION_USD` / `GEMINI_OUTPUT_PRICE_PER_MILLION_USD` | `-1` / `-1` | Tarifas USD/1M tokens (negativo = indisponível; nunca exibido como US$ 0,00). |
| Grok *(inativo)* | `GROK_ENABLED` | **`false`** | Obrigatório `false` na política Gemini-only (`true` falha no startup). |
| Grok *(inativo)* | `GROK_DATA_PROCESSING_APPROVED` | **`false`** | Obrigatório `false` na política Gemini-only (`true` falha no startup). |
| Grok *(inativo)* | `GROK_API_KEY` | *(vazio)* | Não exigido e não utilizado nesta fase. |
| Grok *(inativo)* | `GROK_MODEL` / `GROK_REASONING_EFFORT` / `GROK_BASE_URL` / `GROK_TIMEOUT_MS` / `GROK_MAX_OUTPUT_TOKENS` / `GROK_*_PRICE_PER_MILLION_USD` | *reservados* | Propriedades mantidas apenas para a abstração arquitetural inativa. |

---

## 12. Procedimento futuro de homologação real e kill switch

> **Status de homologação:** a integração real com a API do Google Gemini **ainda não foi homologada** — todos os testes automatizados usam mocks ou servidor HTTP local. A homologação real permanece pendente de ambiente de staging autorizado.

1. **Staging (pendente de aprovação humana):** confirmar termos/tier e preços vigentes do Google AI na data da ativação; configurar `GEMINI_API_KEY`, `GEMINI_ENABLED=true`, `GEMINI_DATA_PROCESSING_APPROVED=true` e tarifas no cofre de variáveis de staging (nunca no Git); validar smoke test do Gemini Flash-Lite, métricas (`PROVIDER_GEMINI_*`), latência dentro de `AI_TOTAL_TIMEOUT_MS`, isolamento multi-tenant e redação de logs.
2. **Produção:** promover apenas após aprovação formal da validação em staging; monitorar `PROVIDER_ERRORS`, `PROVIDER_SAFETY_REFUSALS`, `PROVIDER_GEMINI_USAGE_UNKNOWN`, `PROVIDER_GEMINI_COST_MICRO_USD` e `ESTIMATED_COST_UNAVAILABLE`.
3. **Kill switch emergencial:** configurar `GEMINI_ENABLED=false` (ou `GEMINI_DATA_PROCESSING_APPROVED=false`) para desativar imediatamente chamadas externas mantendo dashboard e cardápio 100% operacionais com resposta segura `AI_UNAVAILABLE` (HTTP 503) sem consumo de cota.
4. **Provedor adicional futuro:** qualquer eventual reativação do Grok ou inclusão de terceiro provedor exige decisão formal de produto, revisão de privacidade (D-11 / `store=false`), implementação de `AiProvider` com `AiRequestDeadline`, `FailureType` tipado, tarifa independente em `AssistantMetricsService` e revogação explícita da trava Gemini-only em `AiProviderConfiguration`.
