package com.borae.assistant;

import com.borae.assistant.AiProviderFailure.AiProviderException;
import com.borae.assistant.AiProviderFailure.FailureType;
import com.borae.catalog.Menu;
import com.borae.catalog.MenuCategory;
import com.borae.catalog.MenuCategoryRepository;
import com.borae.catalog.MenuProduct;
import com.borae.catalog.MenuProductRepository;
import com.borae.catalog.MenuRepository;
import com.borae.identity.Restaurant;
import com.borae.identity.RestaurantMembership;
import com.borae.identity.RestaurantMembershipRepository;
import com.borae.identity.RestaurantRepository;
import com.borae.identity.RestaurantRole;
import com.borae.identity.UserAccount;
import com.borae.identity.UserAccountRepository;
import com.borae.security.JwtService;
import com.borae.security.RateLimitService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Testes de integração completos do Copiloto de IA do Dashboard em PostgreSQL 16 (Flyway) com
 * cadeia real do Spring Security, JWT, isolamento multi-tenant, minimização de contexto, cota
 * compartilhada, concorrência, métricas com uso desconhecido e política Gemini-only.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class DashboardAssistantPostgresIntegrationTest {

    private static PostgreSQLContainer<?> postgresContainer;

    @DynamicPropertySource
    static void configurePostgresProperties(DynamicPropertyRegistry registry) {
        String externalUrl = System.getProperty("test.postgres.url");
        if (externalUrl != null && !externalUrl.isBlank()) {
            registry.add("spring.datasource.url", () -> externalUrl);
            registry.add("spring.datasource.username", () -> System.getProperty("test.postgres.username", "postgres"));
            registry.add("spring.datasource.password", () -> System.getProperty("test.postgres.password", "postgres"));
        } else {
            if (postgresContainer == null) {
                postgresContainer = new PostgreSQLContainer<>("postgres:16-alpine");
                postgresContainer.start();
            }
            registry.add("spring.datasource.url", postgresContainer::getJdbcUrl);
            registry.add("spring.datasource.username", postgresContainer::getUsername);
            registry.add("spring.datasource.password", postgresContainer::getPassword);
        }
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.flyway.enabled", () -> "true");
        registry.add("security.rate-limit.storage-mode", () -> "postgres");
        registry.add("security.rate-limit.peak-max", () -> "500");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserAccountRepository userRepository;
    @Autowired private RestaurantRepository restaurantRepository;
    @Autowired private RestaurantMembershipRepository membershipRepository;
    @Autowired private MenuRepository menuRepository;
    @Autowired private MenuCategoryRepository categoryRepository;
    @Autowired private MenuProductRepository productRepository;
    @Autowired private JwtService jwtService;
    @Autowired private RateLimitService rateLimitService;
    @Autowired private AiProviderOrchestrator orchestrator;
    @Autowired private AssistantQuotaService quotaService;

    @MockitoBean
    private GeminiFlashLiteProvider geminiProvider;

    @MockitoBean
    private GrokAiProvider grokProvider;

    private Restaurant restaurantA;
    private Restaurant restaurantB;
    private Restaurant inactiveRestaurant;
    private UserAccount ownerA;
    private UserAccount managerA;
    private UserAccount staffA;
    private UserAccount outsiderUser;
    private UserAccount ownerB;
    private UserAccount inactiveMemberUser;
    private UserAccount inactiveUser;

    private String ownerAToken;
    private String managerAToken;
    private String staffAToken;
    private String outsiderToken;
    private String ownerBToken;
    private String inactiveMemberToken;
    private String inactiveUserToken;

    @BeforeEach
    void setUp() {
        rateLimitService.resetAll();
        orchestrator.resetCircuitBreakers();
        jdbcTemplate.update("DELETE FROM assistant_daily_quota");
        jdbcTemplate.update("DELETE FROM assistant_ip_rate_limit");
        jdbcTemplate.update("DELETE FROM assistant_daily_metrics");
        jdbcTemplate.update("DELETE FROM assistant_daily_product_metrics");

        String suffix = UUID.randomUUID().toString().substring(0, 8);

        restaurantA = new Restaurant("Cantina Alpha", "cantina-alpha-" + suffix, "Massas artesanais");
        restaurantA.updateProfile(
                "Cantina Alpha", "cantina-alpha-" + suffix, "Massas artesanais",
                "(11) 3000-1111", "(11) 98888-7777", "@cantinaalpha", "https://alpha.example.com",
                "Rua Secreta Alpha, 404", null, null, "Italiana"
        );
        restaurantA.publish();
        restaurantA = restaurantRepository.save(restaurantA);

        Menu menuA = new Menu(restaurantA, "Almoço", "Servido até 15h", 0);
        menuA.publish();
        menuA = menuRepository.save(menuA);
        MenuCategory catA = categoryRepository.save(new MenuCategory(menuA, "Massas", null, 0));
        productRepository.save(new MenuProduct(catA, "Nhoque Artesanal", "Molho de tomate", 3890L, 0,
                List.of("batata", "tomate"), List.of()));

        restaurantB = new Restaurant("Bistrô Beta", "bistro-beta-" + suffix, "Culinária francesa");
        restaurantB.publish();
        restaurantB = restaurantRepository.save(restaurantB);

        inactiveRestaurant = new Restaurant("Restaurante Inativo", "inativo-" + suffix, "Desativado");
        inactiveRestaurant = restaurantRepository.save(inactiveRestaurant);
        jdbcTemplate.update("UPDATE restaurant SET active = false WHERE id = ?", inactiveRestaurant.getId());

        ownerA = userRepository.save(new UserAccount("Owner Alpha", "owner-a-" + suffix + "@borae.test", "hash"));
        managerA = userRepository.save(new UserAccount("Manager Alpha", "manager-a-" + suffix + "@borae.test", "hash"));
        staffA = userRepository.save(new UserAccount("Staff Alpha", "staff-a-" + suffix + "@borae.test", "hash"));
        outsiderUser = userRepository.save(new UserAccount("Outsider", "outsider-" + suffix + "@borae.test", "hash"));
        ownerB = userRepository.save(new UserAccount("Owner Beta", "owner-b-" + suffix + "@borae.test", "hash"));
        inactiveMemberUser = userRepository.save(new UserAccount("Ex-Manager", "exmgr-" + suffix + "@borae.test", "hash"));
        inactiveUser = userRepository.save(new UserAccount("Inactive User", "inactive-" + suffix + "@borae.test", "hash"));
        jdbcTemplate.update("UPDATE user_account SET active = false WHERE id = ?", inactiveUser.getId());

        membershipRepository.save(new RestaurantMembership(ownerA, restaurantA, RestaurantRole.OWNER));
        membershipRepository.save(new RestaurantMembership(managerA, restaurantA, RestaurantRole.MANAGER));
        membershipRepository.save(new RestaurantMembership(staffA, restaurantA, RestaurantRole.STAFF));
        membershipRepository.save(new RestaurantMembership(ownerA, inactiveRestaurant, RestaurantRole.OWNER));
        membershipRepository.save(new RestaurantMembership(ownerB, restaurantB, RestaurantRole.OWNER));
        RestaurantMembership revoked = membershipRepository.save(
                new RestaurantMembership(inactiveMemberUser, restaurantA, RestaurantRole.MANAGER));
        revoked.deactivate();
        membershipRepository.save(revoked);

        ownerAToken = jwtService.generateToken(ownerA.getEmail());
        managerAToken = jwtService.generateToken(managerA.getEmail());
        staffAToken = jwtService.generateToken(staffA.getEmail());
        outsiderToken = jwtService.generateToken(outsiderUser.getEmail());
        ownerBToken = jwtService.generateToken(ownerB.getEmail());
        inactiveMemberToken = jwtService.generateToken(inactiveMemberUser.getEmail());
        inactiveUserToken = jwtService.generateToken(inactiveUser.getEmail());

        when(geminiProvider.id()).thenReturn(AiProviderId.GEMINI);
        when(grokProvider.id()).thenReturn(AiProviderId.GROK);
        when(geminiProvider.isAvailable()).thenReturn(true);
        when(grokProvider.isAvailable()).thenReturn(true);
    }

    @Test
    void enforcesAuthenticationRoleAndMultiTenantIsolationForInteractionsAndMetrics() throws Exception {
        when(geminiProvider.recommend(any())).thenReturn(
                AiProviderResponse.of(AiProviderId.GEMINI, "Sugestão consultiva.", List.of(), 120, 40)
        );
        String payload = objectMapper.writeValueAsString(Map.of("message", "Analise o cardápio"));

        // 1. Sem autenticação -> 401
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId()))
                .andExpect(status().isUnauthorized());

        // 2. Usuário inativo -> 401
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inactiveUserToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + inactiveUserToken))
                .andExpect(status().isUnauthorized());

        // 3. STAFF -> 403 em interações e métricas
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + staffAToken))
                .andExpect(status().isForbidden());

        // 4. Usuário sem vínculo, outro tenant, vínculo inativo, restaurante inativo e ID inexistente -> 403 (sem enumeração)
        for (String token : List.of(outsiderToken, ownerBToken, inactiveMemberToken)) {
            mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
        for (UUID blockedRestaurantId : List.of(inactiveRestaurant.getId(), UUID.randomUUID())) {
            mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", blockedRestaurantId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", blockedRestaurantId)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken))
                    .andExpect(status().isForbidden());
        }

        // 5. OWNER e MANAGER ativos -> 200 OK
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").value("Sugestão consultiva."))
                .andExpect(jsonPath("$.remainingRestaurant").value(99));

        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingRestaurant").value(98));

        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interactions").value(2))
                .andExpect(jsonPath("$.consumedToday").value(2));

        // 6. Métricas de Tenant B permanecem completamente isoladas (zero vazamento de Tenant A)
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantB.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerBToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interactions").value(0))
                .andExpect(jsonPath("$.consumedToday").value(0));

        verify(grokProvider, never()).recommend(any());
    }

    @Test
    void minimizesContextSentToGeminiAndDoesNotPersistPromptsOrExposePrivateData() throws Exception {
        ArgumentCaptor<AiProviderRequest> captor = ArgumentCaptor.forClass(AiProviderRequest.class);
        when(geminiProvider.recommend(captor.capture())).thenReturn(
                AiProviderResponse.of(AiProviderId.GEMINI, "Foque nos pratos de maior giro.", List.of(), 150, 45)
        );

        String secretPrompt = "Pergunta confidencial nao-persistir-99182";
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", secretPrompt))))
                .andExpect(status().isOk());

        AiProviderRequest sent = captor.getValue();
        assertNotNull(sent.deadline(), "O deadline monotônico global deve cobrir todo o fluxo.");
        String contextJson = sent.catalogJson();
        assertTrue(contextJson.contains("Cantina Alpha"));
        assertTrue(contextJson.contains("Italiana"));
        assertTrue(contextJson.contains("Nhoque Artesanal"));
        assertFalse(contextJson.contains("Rua Secreta Alpha"));
        assertFalse(contextJson.contains("3000-1111"));
        assertFalse(contextJson.contains("98888-7777"));
        assertFalse(contextJson.contains("@cantinaalpha"));
        assertFalse(contextJson.contains("alpha.example.com"));
        assertFalse(contextJson.contains(ownerA.getEmail()));

        // Nenhuma tabela de métricas contém conteúdo textual da conversa
        Integer leaked = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM assistant_daily_metrics WHERE metric_key LIKE '%99182%'", Integer.class);
        assertEquals(0, leaked);
    }

    @Test
    void reportsUnknownUsageAndUnavailableCostWithoutZeroMaskingAndDoesNotBurnQuotaWhenProviderDisabled() throws Exception {
        // 1. Gemini desabilitado -> 503 sem consumir cota
        when(geminiProvider.isAvailable()).thenReturn(false);
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", "Teste desabilitado"))))
                .andExpect(status().isServiceUnavailable());

        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consumedToday").value(0));

        // 2. Gemini habilitado mas falha com 503 sem metadados de uso -> registra unknownUsageCount=1 e estimatedCostUsd=null
        when(geminiProvider.isAvailable()).thenReturn(true);
        when(geminiProvider.recommend(any())).thenThrow(
                new AiProviderException(AiProviderId.GEMINI, FailureType.HTTP_5XX, 503, "Erro temporário")
        );
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("message", "Teste erro 503"))))
                .andExpect(status().isServiceUnavailable());

        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consumedToday").value(1))
                .andExpect(jsonPath("$.providerErrors").value(1))
                .andExpect(jsonPath("$.inputTokens").value(0))
                .andExpect(jsonPath("$.outputTokens").value(0))
                .andExpect(jsonPath("$.unknownUsageCount").value(1))
                .andExpect(jsonPath("$.unavailableCostCount").value(1))
                .andExpect(jsonPath("$.estimatedCostUsd").value(nullValue()));

        verify(grokProvider, never()).recommend(any());
    }

    @Test
    void enforcesSharedDailyQuotaAndBlocksConcurrentDuplicateCalls() throws Exception {
        // 1. Chamada simultânea duplicada do mesmo usuário + restaurante -> 429 sem duplo consumo
        CountDownLatch inProvider = new CountDownLatch(1);
        CountDownLatch releaseProvider = new CountDownLatch(1);
        when(geminiProvider.recommend(any())).thenAnswer(invocation -> {
            inProvider.countDown();
            releaseProvider.await(5, TimeUnit.SECONDS);
            return AiProviderResponse.of(AiProviderId.GEMINI, "Resposta única.", List.of(), 80, 20);
        });

        String payload = objectMapper.writeValueAsString(Map.of("message", "Consulta simultânea"));
        var executor = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> first = executor.submit(() -> mockMvc.perform(
                            post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                                    .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andReturn().getResponse().getStatus());
            assertTrue(inProvider.await(5, TimeUnit.SECONDS));

            mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                            .contentType(MediaType.APPLICATION_JSON).content(payload))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                    .andExpect(jsonPath("$.code").value("CONCURRENT_REQUEST_IN_PROGRESS"));

            releaseProvider.countDown();
            assertEquals(200, first.get(5, TimeUnit.SECONDS));
        } finally {
            releaseProvider.countDown();
            executor.shutdownNow();
        }

        // 2. Cota compartilhada (100/dia) nunca é ultrapassada mesmo sob concorrência
        jdbcTemplate.update("DELETE FROM assistant_daily_quota");
        var pool = Executors.newFixedThreadPool(10);
        var startGate = new CountDownLatch(1);
        try {
            List<Future<Boolean>> futures = new ArrayList<>();
            for (int i = 0; i < 120; i++) {
                futures.add(pool.submit(() -> {
                    startGate.await();
                    try {
                        quotaService.consumeRestaurantInteraction(restaurantA.getId());
                        return true;
                    } catch (AssistantQuotaService.AssistantQuotaExceededException expected) {
                        return false;
                    }
                }));
            }
            startGate.countDown();
            int accepted = 0;
            for (Future<Boolean> f : futures) {
                if (f.get()) accepted++;
            }
            assertEquals(AssistantQuotaService.RESTAURANT_DAILY_LIMIT, accepted);
        } finally {
            pool.shutdownNow();
        }

        // 101ª tentativa pelo controller retorna 429 estruturado com Retry-After
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/interactions", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("DAILY_QUOTA_EXCEEDED"))
                .andExpect(jsonPath("$.scope").value("RESTAURANT"));
    }

    @Test
    void metricsRefreshUsesDedicatedSharedPostgresRuleAndBlocksAfter60RequestsPerMinute() throws Exception {
        String metricsPathA = "/api/v1/restaurants/" + restaurantA.getId() + "/assistant/dashboard/metrics";
        RateLimitService.RateLimitRule metricsRule = rateLimitService.resolveRule("GET", metricsPathA);
        assertEquals("dashboard-assistant-metrics", metricsRule.name());
        assertEquals(60, metricsRule.maxRequests());
        assertEquals(60_000L, metricsRule.windowMs());
        assertTrue(metricsRule.useSharedStorage(), "A regra de métricas deve usar armazenamento compartilhado no PostgreSQL.");
        assertFalse(metricsRule.scopeByIpOnly(), "A regra de métricas deve isolar por sujeito autenticado quando disponível.");

        // 1. Aceita exatamente 60 requisições autenticadas na janela de 1 minuto (sem herdar limite legado de 20/dia)
        for (int i = 1; i <= 60; i++) {
            mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken))
                    .andExpect(status().isOk())
                    .andExpect(header().string("X-RateLimit-Limit", "60"))
                    .andExpect(header().string("X-RateLimit-Remaining", String.valueOf(60 - i)))
                    .andExpect(jsonPath("$.consumedToday").value(0));
        }

        // 2. A 61ª requisição do mesmo usuário na janela é bloqueada com HTTP 429 + Retry-After
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(header().string("X-RateLimit-Limit", "60"))
                .andExpect(header().string("X-RateLimit-Remaining", "0"))
                .andExpect(jsonPath("$.error").value("rate_limit"));

        // 3. Contador efetivamente persistido na tabela compartilhada security_rate_limit do PostgreSQL
        String expectedBucketKey = rateLimitService.buildSubjectKey(metricsRule, "127.0.0.1", ownerA.getEmail());
        Integer persistedCount = jdbcTemplate.queryForObject(
                "SELECT request_count FROM security_rate_limit WHERE bucket_key = ?",
                Integer.class,
                expectedBucketKey
        );
        assertEquals(61, persistedCount, "O contador de métricas deve estar persistido no PostgreSQL compartilhado.");

        // 4. Isolamento entre usuários e restaurantes conforme a estratégia de chave (usuario:<hmac>:dashboard-assistant-metrics)
        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerAToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "59"));

        mockMvc.perform(get("/api/v1/restaurants/{id}/assistant/dashboard/metrics", restaurantB.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerBToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-RateLimit-Remaining", "59"));

        // 5. Consultas de métricas nunca consomem a cota diária compartilhada do assistente (100/dia)
        Integer quotaRows = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM assistant_daily_quota", Integer.class);
        assertEquals(0, quotaRows);
    }

    @Test
    void enforcesAuthorizationAndMultiTenantIsolationOnAllAdministrativeActionRoutes() throws Exception {
        String availPreview = objectMapper.writeValueAsString(Map.of(
                "productName", "Nhoque Artesanal",
                "targetAvailability", "UNAVAILABLE"
        ));
        String availConfirm = objectMapper.writeValueAsString(Map.of(
                "productName", "Nhoque Artesanal",
                "expectedCurrentAvailability", "AVAILABLE",
                "targetAvailability", "UNAVAILABLE"
        ));
        String commercialPreview = objectMapper.writeValueAsString(Map.of(
                "productName", "Nhoque Artesanal",
                "requestedPriceInCents", 4190L,
                "requestedDescription", "Nhoque com molho pelati"
        ));
        String commercialConfirm = objectMapper.writeValueAsString(Map.of(
                "productName", "Nhoque Artesanal",
                "expectedPriceInCents", 3890L,
                "expectedDescription", "Molho de tomate",
                "requestedPriceInCents", 4190L,
                "requestedDescription", "Nhoque com molho pelati"
        ));

        List<Map.Entry<String, String>> routes = List.of(
                Map.entry("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-availability/preview", availPreview),
                Map.entry("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-availability/confirm", availConfirm),
                Map.entry("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-commercial-details/preview", commercialPreview),
                Map.entry("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-commercial-details/confirm", commercialConfirm)
        );

        for (var route : routes) {
            // Sem autenticação -> 401
            mockMvc.perform(post(route.getKey(), restaurantA.getId())
                            .contentType(MediaType.APPLICATION_JSON).content(route.getValue()))
                    .andExpect(status().isUnauthorized());

            // STAFF, sem vínculo, outro tenant e vínculo inativo -> 403
            for (String token : List.of(staffAToken, outsiderToken, ownerBToken, inactiveMemberToken)) {
                mockMvc.perform(post(route.getKey(), restaurantA.getId())
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON).content(route.getValue()))
                        .andExpect(status().isForbidden());
            }

            // Restaurante inativo -> 403
            mockMvc.perform(post(route.getKey(), inactiveRestaurant.getId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                            .contentType(MediaType.APPLICATION_JSON).content(route.getValue()))
                    .andExpect(status().isForbidden());
        }

        // OWNER autorizado gera prévia com sucesso (sem mutar) e confirma apenas na etapa explícita
        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-availability/preview", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(availPreview))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentAvailability").value("AVAILABLE"))
                .andExpect(jsonPath("$.requestedAvailability").value("UNAVAILABLE"));

        mockMvc.perform(post("/api/v1/restaurants/{id}/assistant/dashboard/actions/product-commercial-details/preview", restaurantA.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + managerAToken)
                        .contentType(MediaType.APPLICATION_JSON).content(commercialPreview))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentPriceInCents").value(3890))
                .andExpect(jsonPath("$.requestedPriceInCents").value(4190));
    }

    /**
     * Comprova diretamente em {@link RateLimitService#resolveRule(String, String)} que as três rotas
     * do copiloto do dashboard resolvem para suas regras dedicadas (com armazenamento compartilhado
     * no PostgreSQL e limites por minuto) em vez de cair na regra legada {@code gastronomic-assistant}
     * (20/dia) ou na regra pública {@code public-assistant-edge}.
     *
     * <p>Este teste valida exclusivamente o mapeamento de regras em {@code resolveRule()}; a aplicação
     * ponta a ponta pelo filtro HTTP em PostgreSQL é comprovada por
     * {@link #metricsRefreshUsesDedicatedSharedPostgresRuleAndBlocksAfter60RequestsPerMinute()}.</p>
     */
    @Test
    void dashboardRateLimitRulesAreIndependentOfLegacyPublicAssistantRule() {
        RateLimitService.RateLimitRule interactionsRule = rateLimitService.resolveRule(
                "POST", "/api/v1/restaurants/" + restaurantA.getId() + "/assistant/dashboard/interactions");
        RateLimitService.RateLimitRule metricsRule = rateLimitService.resolveRule(
                "GET", "/api/v1/restaurants/" + restaurantA.getId() + "/assistant/dashboard/metrics");
        RateLimitService.RateLimitRule actionsRule = rateLimitService.resolveRule(
                "POST", "/api/v1/restaurants/" + restaurantA.getId() + "/assistant/dashboard/actions/product-availability/preview");
        RateLimitService.RateLimitRule publicRule = rateLimitService.resolveRule(
                "POST", "/api/v1/public/restaurants/demo/assistant/interactions");
        RateLimitService.RateLimitRule legacyRule = rateLimitService.resolveRule(
                "POST", "/api/v1/restaurants/" + restaurantA.getId() + "/assistant/legacy-endpoint");

        assertEquals("dashboard-assistant-interactions", interactionsRule.name());
        assertEquals(20, interactionsRule.maxRequests());
        assertEquals(60_000L, interactionsRule.windowMs());
        assertTrue(interactionsRule.useSharedStorage());
        assertFalse(interactionsRule.scopeByIpOnly());

        assertEquals("dashboard-assistant-metrics", metricsRule.name());
        assertEquals(60, metricsRule.maxRequests());
        assertEquals(60_000L, metricsRule.windowMs());
        assertTrue(metricsRule.useSharedStorage());
        assertFalse(metricsRule.scopeByIpOnly());

        assertEquals("dashboard-assistant-actions", actionsRule.name());
        assertEquals(30, actionsRule.maxRequests());
        assertEquals(60_000L, actionsRule.windowMs());
        assertTrue(actionsRule.useSharedStorage());
        assertFalse(actionsRule.scopeByIpOnly());

        assertEquals("public-assistant-edge", publicRule.name());
        assertEquals(60, publicRule.maxRequests());
        assertEquals(60_000L, publicRule.windowMs());
        assertTrue(publicRule.scopeByIpOnly());

        assertEquals("gastronomic-assistant", legacyRule.name());
        assertEquals(20, legacyRule.maxRequests());
        assertEquals(86_400_000L, legacyRule.windowMs());
    }
}
