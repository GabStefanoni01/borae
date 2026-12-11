# Especificação de módulo — Assistente gastronômico

**Status:** assistente público no cardápio e copiloto autenticado no dashboard. O copiloto oferece orientação consultiva contextualizada com o perfil, cardápios, categorias, produtos, preços cadastrados, ingredientes, adicionais, disponibilidade e horários do restaurante. Nesta etapa não executa mutações nem consulta dados de vendas/pedidos, pois esses módulos ainda não possuem APIs implementadas. A tela de métricas apresenta indicadores agregados dos dois fluxos. O único provedor aprovado é **Gemini Flash-Lite**; Grok/xAI permanece desativado e qualquer tentativa de habilitar fallback deve falhar na inicialização. Ativação em produção depende de configuração humana das variáveis de ambiente e aprovação dos termos do Google.

## Provedor e arquitetura de integração — D-10

- Google Gemini é o provedor aprovado. O único modelo escolhido nesta fase é Gemini Flash-Lite. A modalidade de faturamento e os limites efetivos devem ser validados antes de produção; esta decisão não aprova automaticamente plano gratuito ou pago.
- Somente o backend Java/Spring Boot integra com a API do provedor; o frontend conversa exclusivamente com a API do Boraê.
- Manter credenciais em segredos/variáveis de ambiente do servidor. Nunca incluir chaves no frontend, repositório, logs ou respostas.
- Isolar a integração atrás de uma interface interna de provedor/serviço de IA, mantendo o domínio e os casos de uso independentes do SDK e dos tipos específicos do Gemini.
- O backend seleciona o restaurante e monta o contexto mínimo a partir do catálogo publicado; o modelo não acessa banco, ferramentas administrativas nem dados de outros restaurantes.
- Aplicar rate limits por sessão/IP e controles de custo/consumo com visibilidade por restaurante.
- Em falha, timeout ou saída inválida, manter a navegação disponível e recorrer à busca/filtros convencionais.

Cotas aprovadas: até 20 interações por consumidor por dia e até 100 por restaurante por dia, aplicadas simultaneamente. Cada interação também terá limite de tokens, cujo valor será definido como parâmetro técnico antes de produção. Registrar tokens/consumo, latência, falhas e custo estimado por restaurante sem persistir conversas completas. Configurar a versão estável exata do Gemini Flash-Lite no momento da implementação. Revisar termos de uso de dados, faturamento e limites vigentes do Google antes de produção. A decisão não implica integração implementada.

## 1. Objetivo

Ajudar o consumidor a encontrar pratos adequados ao que deseja, usando somente os itens reais do cardápio do restaurante em contexto.

## 2. Contexto permitido

O assistente pode considerar:
- Mensagem do consumidor.
- Restaurante/menu selecionado.
- Preço atual, categoria, descrição e ingredientes declarados.
- Preferências voluntariamente informadas.
- Disponibilidade consultada no backend.

Não deve receber dados privados de outros restaurantes, credenciais, dados desnecessários de conta ou informações pessoais não relacionadas à recomendação.

## 3. Fluxo

1. Consumidor abre assistente no cardápio do restaurante.
2. Frontend envia pergunta e filtros ao backend.
3. Backend identifica restaurante pelo slug/escopo público e carrega catálogo publicado.
4. Backend prepara contexto mínimo e chama serviço de IA.
5. Serviço retorna IDs de produtos candidatos e justificativas.
6. Backend valida cada ID contra catálogo, preço e disponibilidade atuais.
7. Backend remove referências inválidas e devolve resposta estruturada.
8. Frontend apresenta cards de produtos com link para detalhes.

## 4. Contrato de saída

Cada recomendação deve incluir:
- productId real.
- nome e preço obtidos do catálogo pelo backend.
- justificativa curta e baseada em atributos cadastrados.
- sinalização de disponibilidade.
- composição baseada nos ingredientes cadastrados pelo restaurante.

O texto gerado pelo modelo não é fonte de verdade para preço, ingredientes ou disponibilidade.

## 5. Regras de segurança e confiabilidade

- IA não consulta banco diretamente.
- IA não cria produtos nem promoções.
- IA não inventa disponibilidade.
- Prompt injection em descrição de produto ou mensagem do consumidor deve ser tratado como conteúdo não confiável.
- Backend valida saída estruturada e descarta IDs não pertencentes ao restaurante.
- Rate limit por sessão/IP e limites de custo.
- Timeout, retry limitado e fallback para busca/filtros tradicionais.
- Não expor prompt de sistema, chaves ou chain-of-thought.
- Guardar métricas e logs sem conteúdo pessoal desnecessário.

## 6. Uso dos ingredientes

- Usar somente a lista de ingredientes cadastrada pelo restaurante para explicar a composição do prato.
- Não presumir ingredientes, receitas ou modos de preparo que não estejam informados.
- A lista é informativa e não representa uma declaração técnica de alergênicos ou de ausência de contaminação cruzada.
- Se o consumidor perguntar sobre segurança para uma alergia, orientar que confirme diretamente com o estabelecimento; nunca garantir segurança alimentar com base apenas no cardápio.

## 7. Experiência

- Sugestões devem mostrar por que foram recomendadas.
- Oferecer filtros de preço/categoria e opção de refazer.
- Se nenhum item atender, informar claramente; não preencher com itens inventados.
- O consumidor deve poder continuar navegando sem usar IA.

## 8. Métricas e privacidade — D-11

Não persistir conversas, prompts ou respostas completas. Armazenar somente eventos analíticos e métricas agregadas vinculados ao restaurante, sem conteúdo textual das mensagens ou identificadores pessoais.

Métricas por restaurante:
- Quantidade de interações com o assistente.
- Produtos recomendados e frequência de recomendação por produto.
- Cliques nas recomendações e taxa de clique.
- Interações sem recomendação adequada/sem resultado.
- Latência/tempo de resposta.
- Erros, timeouts, respostas inválidas e acionamentos de fallback.
- Quantidade de chamadas e consumo de tokens, quando disponibilizados pelo provedor.

Exibir somente para usuários autorizados daquele restaurante, respeitando o isolamento multi-tenant. Definir retenção mínima necessária para os agregados na implementação. Logs técnicos não devem conter mensagens completas.

Cliques indicam interesse, não comprovam compra ou conversão. Métricas de pedidos/vendas dependem de integração confiável com pedidos, fora deste recorte.

## 9. Critérios de aceite
- Nenhum produto fora do restaurante pode ser retornado.
- Produto não publicado ou indisponível não é sugerido como disponível.
- Preço exibido vem do backend.
- Timeout/falha da IA não bloqueia cardápio.
- Respostas sobre composição correspondem aos ingredientes cadastrados e não inventam componentes.
- Testes incluem prompt injection, saída malformada e IDs inventados.


## Parâmetros aprovados em 13/11/2026

- Modelo único: Gemini Flash-Lite.
- Cotas simultâneas: 20 interações por consumidor/dia e 100 por restaurante/dia.
- Limite de tokens por interação: obrigatório, valor a parametrizar antes de produção.
- Registrar consumo, tokens disponíveis, latência, erros e custo estimado por restaurante.
- Não persistir conversas, prompts ou respostas completas; manter somente métricas/eventos agregados, conforme D-11.
- O backend aplica as cotas e nunca expõe a chave do Gemini ao frontend.

Consulte [Decisões comerciais e operacionais](DECISIONS_COMMERCIAL_AND_OPERATIONS.md) para as condições completas.


## Copiloto de gestão no dashboard

- **Política de provedor (Gemini-only):** somente **Gemini Flash-Lite** é permitido nesta fase. `AI_FALLBACK_ENABLED`, `AI_FALLBACK_ON_AUTH_OR_CONFIG_ERROR`, `GROK_ENABLED` e `GROK_DATA_PROCESSING_APPROVED` devem permanecer `false`; qualquer configuração incompatível falha na inicialização (`IllegalStateException`, fail-closed). Nenhuma credencial do Grok é exigida e nenhuma chamada ao Grok ocorre em qualquer fluxo.
- **Endpoints autenticados:** `POST /api/v1/restaurants/{restaurantId}/assistant/dashboard/interactions` e `GET /api/v1/restaurants/{restaurantId}/assistant/dashboard/metrics`.
- **Autorização e isolamento multi-tenant:** somente usuários ativos com vínculo ativo (`OWNER` ou `MANAGER`) em restaurante ativo podem acessar interações, ações revisadas e métricas. `STAFF`, usuários sem vínculo, vínculos inativos, restaurantes inativos e outros tenants recebem `403 Forbidden` (sem permitir enumeração); usuários não autenticados ou inativos recebem `401 Unauthorized`.
- **Minimização de dados enviados ao Gemini:** o contexto é montado em transação somente leitura e restrito ao restaurante autorizado, contendo apenas nome do restaurante, categoria gastronômica, descrição pública, status de publicação, cardápios/categorias, até 80 produtos ativos (com ingredientes/adicionais) e horários. **Não são enviados automaticamente** endereço completo, telefone, WhatsApp, Instagram, website, dados de usuários/membros ou informações privadas.
- **Cotas, concorrência e rate limiting:**
  - Cota diária compartilhada de **100 interações/dia por restaurante** (compartilhada com o assistente público, atômica e distribuída no PostgreSQL via `AssistantQuotaService`); provedor desabilitado não consome cota.
  - Rate limiting distribuído via PostgreSQL (`security_rate_limit`, isolado por usuário autenticado via chave HMAC) e independente da regra legada de 20/dia e da borda pública:
    - Interações (`dashboard-assistant-interactions`): **20 req/min**, armazenamento compartilhado PostgreSQL (`useSharedStorage=true`).
    - Métricas (`dashboard-assistant-metrics`): **60 req/min**, armazenamento compartilhado PostgreSQL (`useSharedStorage=true`), sem consumir a cota diária de interações.
    - Ações administrativas (`dashboard-assistant-actions`): **30 req/min**, armazenamento compartilhado PostgreSQL (`useSharedStorage=true`).
  - Proteção contra chamadas simultâneas duplicadas por usuário + restaurante (`429 Too Many Requests` com `Retry-After` e código `CONCURRENT_REQUEST_IN_PROGRESS`). **Limitação conhecida de escalabilidade:** tanto a trava `inFlightKeys` (`ConcurrentHashMap`) quanto o `AiProviderCircuitBreaker` atuam **localmente em cada instância da JVM** (adequados ao deploy MVP de instância única; caso o backend escale horizontalmente para múltiplas instâncias, a trava de concorrência deve migrar para lock distribuído com TTL curto em PostgreSQL ou Redis).
- **Privacidade e métricas agregadas (D-11):** nenhuma conversa, prompt ou resposta é persistida no banco, logs ou storage do navegador; o estado do chat vive apenas em memória na tela e é limpo automaticamente na troca de restaurante e pela ação explícita **Nova conversa**. A tela de métricas expõe apenas indicadores agregados do restaurante autorizado, diferenciando explicitamente uso desconhecido (`unknownUsageCount` → exibido como *Desconhecido*, nunca como zero real) e custo indisponível (`estimatedCostUsd=null` / `unavailableCostCount` → exibido como *Indisponível*).
- **Aprovação de processamento externo e status de homologação:** a homologação real com a API do Google Gemini **permanece pendente de staging** (nenhum fallback Grok está ativo nesta fase).
  - **Local:** `GEMINI_ENABLED=false` e `GEMINI_DATA_PROCESSING_APPROVED=false` por padrão; testes usam adaptadores simulados sem chamadas externas.
  - **Staging:** exige validação prévia de termos do Google AI, chave dedicada no cofre de variáveis, tarifas configuradas (`GEMINI_*_PRICE_PER_MILLION_USD`) e smoke test controlado.
  - **Produção:** exige adicionalmente segredos independentes de alta entropia (`ASSISTANT_SESSION_SECRET`, `ASSISTANT_RATE_LIMIT_SECRET`), `ASSISTANT_SESSION_COOKIE_SECURE=true`, `CORS_ALLOWED_ORIGINS` em HTTPS e aprovação humana explícita.


## Ações administrativas assistidas — primeira operação permitida

O dashboard oferece fluxos administrativos separados do chat para alterar disponibilidade, preço e descrição de um produto:
1. O proprietário/gerente informa o nome exato do produto e o estado desejado.
2. O backend procura o produto somente nos cardápios do restaurante autorizado e retorna uma prévia com estado atual e pretendido.
3. A interface exige uma segunda ação explícita de confirmação.
4. O backend revalida associação e papel OWNER/MANAGER, confirma que o estado atual ainda corresponde ao da prévia, rejeita produtos/cardápios arquivados e registra evento de auditoria.

A IA não chama ferramentas administrativas nem executa comandos livres. Os fluxos atuais alteram apenas disponibilidade, preço e descrição; ingredientes, adicionais, categorias, pedidos, estoque e dados financeiros continuam fora do escopo. Alterações de preço/descrição comparam os valores atuais com a prévia e rejeitam confirmações desatualizadas. Nomes duplicados são rejeitados para evitar alteração do item errado. Toda alteração confirmada gera evento de auditoria.
