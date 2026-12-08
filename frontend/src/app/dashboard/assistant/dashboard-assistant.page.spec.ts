import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { computed, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { API_URL, RestaurantAccess } from '../../auth.service';
import { RestaurantContext, RestaurantRole } from '../restaurant-context.service';
import { AiMetricsPage, DashboardAiMetrics } from './ai-metrics.page';
import { DashboardAssistantPage, describeCopilotError } from './dashboard-assistant.page';

function createContext(restaurantsList?: RestaurantAccess[]) {
  const list = restaurantsList ?? [
    { membershipId: 'm1', restaurantId: 'r1', restaurantName: 'Cantina Alpha', restaurantSlug: 'cantina-alpha', role: 'OWNER' },
    { membershipId: 'm2', restaurantId: 'r2', restaurantName: 'Bistrô Beta', restaurantSlug: 'bistro-beta', role: 'MANAGER' }
  ];
  const restaurants = signal<RestaurantAccess[]>(list);
  const selectedId = signal<string | null>(list[0]?.restaurantId ?? null);
  const selected = computed(() => restaurants().find(r => r.restaurantId === selectedId()) ?? null);
  const role = computed<RestaurantRole | null>(() => selected()?.role ?? null);
  return {
    user: signal({ id: 'u1', fullName: 'Ana Dona', email: 'ana@borae.com' }),
    restaurants,
    selectedId,
    selected,
    role,
    hasRestaurants: computed(() => restaurants().length > 0),
    canViewTeam: computed(() => role() === 'OWNER' || role() === 'MANAGER'),
    canManageTeam: computed(() => role() === 'OWNER'),
    canEditProfile: computed(() => role() === 'OWNER' || role() === 'MANAGER'),
    canManageCatalog: computed(() => role() === 'OWNER' || role() === 'MANAGER'),
    canChangeAvailability: computed(() => role() !== null),
    select: (id: string) => selectedId.set(id)
  };
}

describe('DashboardAssistantPage e AiMetricsPage', () => {
  afterEach(() => {
    TestBed.resetTestingModule();
  });

  it('envia mensagem, bloqueia submissão duplicada em carregamento, limpa conversa ao trocar restaurante e permite iniciar nova conversa', async () => {
    const ctx = createContext();
    TestBed.configureTestingModule({
      imports: [DashboardAssistantPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: RestaurantContext, useValue: ctx }
      ]
    });

    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(DashboardAssistantPage);
    fixture.detectChanges();
    await fixture.whenStable();

    const textarea = fixture.nativeElement.querySelector('textarea[name="message"]') as HTMLTextAreaElement;
    textarea.value = 'Como destacar meus pratos principais?';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();

    const form = fixture.nativeElement.querySelector('form.ai-composer') as HTMLFormElement;
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    // Segunda submissão enquanto ocupado é bloqueada
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    const req = httpMock.expectOne(`${API_URL}/api/v1/restaurants/r1/assistant/dashboard/interactions`);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ message: 'Como destacar meus pratos principais?' });
    expect((fixture.nativeElement.querySelector('button[type="submit"]') as HTMLButtonElement).disabled).toBe(true);

    req.flush({ answer: 'Destaque os pratos com melhor descrição e ingredientes claros.', remainingRestaurant: 99 });
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.nativeElement.textContent).toContain('Destaque os pratos com melhor descrição');
    expect(localStorage.length).toBe(0);
    expect(sessionStorage.length).toBe(0);

    // Ação explícita "Nova conversa" limpa o histórico
    const resetBtn = fixture.nativeElement.querySelector('button[aria-label="Iniciar nova conversa"]') as HTMLButtonElement;
    expect(resetBtn.disabled).toBe(false);
    resetBtn.click();
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.nativeElement.textContent).not.toContain('Como destacar meus pratos principais?');
    expect(fixture.nativeElement.textContent).not.toContain('Destaque os pratos com melhor descrição');

    // Envia nova mensagem em r1 e troca para r2: conversa anterior desaparece completamente
    textarea.value = 'Pergunta exclusiva da Cantina Alpha';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    httpMock.expectOne(`${API_URL}/api/v1/restaurants/r1/assistant/dashboard/interactions`)
      .flush({ answer: 'Resposta exclusiva da Cantina Alpha.', remainingRestaurant: 98 });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Resposta exclusiva da Cantina Alpha.');

    ctx.select('r2');
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.nativeElement.textContent).toContain('Bistrô Beta');
    expect(fixture.nativeElement.textContent).not.toContain('Pergunta exclusiva da Cantina Alpha');
    expect(fixture.nativeElement.textContent).not.toContain('Resposta exclusiva da Cantina Alpha.');

    httpMock.verify();
  });

  it('trata resposta vazia e erros 401, 403, 429, 503 e falha de conexão com mensagens claras', async () => {
    const ctx = createContext();
    TestBed.configureTestingModule({
      imports: [DashboardAssistantPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: RestaurantContext, useValue: ctx }
      ]
    });

    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(DashboardAssistantPage);
    fixture.detectChanges();
    await fixture.whenStable();

    const textarea = fixture.nativeElement.querySelector('textarea[name="message"]') as HTMLTextAreaElement;
    const form = fixture.nativeElement.querySelector('form.ai-composer') as HTMLFormElement;

    // Resposta vazia não insere bolha em branco e exibe aviso compreensível
    textarea.value = 'Teste resposta vazia';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    httpMock.expectOne(`${API_URL}/api/v1/restaurants/r1/assistant/dashboard/interactions`)
      .flush({ answer: '   ', remainingRestaurant: 99 });
    fixture.detectChanges();
    await fixture.whenStable();

    expect(fixture.nativeElement.querySelector('.ai-error')?.textContent).toContain('resposta vazia');

    // Erro 429 (limite atingido)
    textarea.value = 'Teste limite';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    form.dispatchEvent(new Event('submit'));
    fixture.detectChanges();

    httpMock.expectOne(`${API_URL}/api/v1/restaurants/r1/assistant/dashboard/interactions`)
      .flush({ message: 'Limite diário atingido.' }, { status: 429, statusText: 'Too Many Requests' });
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('.ai-error')?.textContent).toContain('Limite diário atingido.');

    expect(describeCopilotError({ status: 0 }, 'fallback')).toContain('conexão');
    expect(describeCopilotError({ status: 401 }, 'fallback')).toContain('sessão expirou');
    expect(describeCopilotError({ status: 403 }, 'fallback')).toContain('proprietários e gerentes');
    expect(describeCopilotError({ status: 503 }, 'fallback')).toContain('temporariamente indisponível');

    httpMock.verify();
  });

  it('bloqueia acesso visual de STAFF tanto no copiloto quanto nas métricas sem disparar requisições', () => {
    const staffCtx = createContext([
      { membershipId: 'm3', restaurantId: 'r1', restaurantName: 'Cantina Alpha', restaurantSlug: 'cantina-alpha', role: 'STAFF' }
    ]);
    TestBed.configureTestingModule({
      imports: [DashboardAssistantPage, AiMetricsPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: RestaurantContext, useValue: staffCtx }
      ]
    });

    const httpMock = TestBed.inject(HttpTestingController);

    const chatFixture = TestBed.createComponent(DashboardAssistantPage);
    chatFixture.detectChanges();
    expect(chatFixture.nativeElement.textContent).toContain('proprietário e gerentes');
    expect(chatFixture.nativeElement.querySelector('form.ai-composer')).toBeNull();

    const metricsFixture = TestBed.createComponent(AiMetricsPage);
    metricsFixture.detectChanges();
    expect(metricsFixture.nativeElement.textContent).toContain('proprietário e gerentes');

    httpMock.verify();
  });

  it('AiMetricsPage representa usage desconhecido como Desconhecido, custo nulo como Indisponível e limpa dados ao trocar de restaurante', () => {
    const ctx = createContext();
    TestBed.configureTestingModule({
      imports: [AiMetricsPage],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: RestaurantContext, useValue: ctx }
      ]
    });

    const httpMock = TestBed.inject(HttpTestingController);
    const fixture = TestBed.createComponent(AiMetricsPage);
    fixture.detectChanges();

    const unknownMetrics: DashboardAiMetrics = {
      days: 7, from: '2026-12-02', to: '2026-12-08',
      interactions: 3, consumedToday: 3, dailyLimit: 100,
      inputTokens: 0, outputTokens: 0, unknownUsageCount: 3,
      estimatedCostUsd: null, unavailableCostCount: 3,
      averageLatencyMs: 410, providerErrors: 3, noResults: 0,
      daily: [{ date: '2026-12-08', interactions: 3 }]
    };

    httpMock.expectOne(`${API_URL}/api/v1/restaurants/r1/assistant/dashboard/metrics?days=7`).flush(unknownMetrics);
    fixture.detectChanges();

    const tokensCard = fixture.nativeElement.querySelector('[data-metric="tokens"]') as HTMLElement;
    const costCard = fixture.nativeElement.querySelector('[data-metric="cost"]') as HTMLElement;
    expect(tokensCard.textContent).toContain('Desconhecido');
    expect(tokensCard.textContent).toContain('3 tentativa(s) sem metadados de uso');
    expect(costCard.textContent).toContain('Indisponível');
    expect(costCard.textContent).not.toContain('$0.00');

    // Troca de restaurante limpa dados antigos imediatamente antes de receber resposta do novo tenant
    ctx.select('r2');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('[data-metric="tokens"]')).toBeNull();

    const betaMetrics: DashboardAiMetrics = {
      days: 7, from: '2026-12-02', to: '2026-12-08',
      interactions: 1, consumedToday: 1, dailyLimit: 100,
      inputTokens: 250, outputTokens: 75, unknownUsageCount: 0,
      estimatedCostUsd: 0.000055, unavailableCostCount: 0,
      averageLatencyMs: 280, providerErrors: 0, noResults: 0,
      daily: [{ date: '2026-12-08', interactions: 1 }]
    };
    httpMock.expectOne(`${API_URL}/api/v1/restaurants/r2/assistant/dashboard/metrics?days=7`).flush(betaMetrics);
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('[data-metric="tokens"]')?.textContent).toContain('325');
    expect(fixture.nativeElement.querySelector('[data-metric="cost"]')?.textContent).toContain('$0.000055');

    httpMock.verify();
  });
});
