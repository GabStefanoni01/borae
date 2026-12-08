import { CurrencyPipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { API_URL } from '../../auth.service';
import { IconComponent } from '../../shared/icon.component';
import { RestaurantContext } from '../restaurant-context.service';
import { PageHeaderComponent, StateComponent } from '../ui/ui.components';
import { describeCopilotError } from './dashboard-assistant.page';

interface DailyMetric { date: string; interactions: number; }
export interface DashboardAiMetrics {
  days: number; from: string; to: string; interactions: number; consumedToday: number; dailyLimit: number;
  inputTokens: number; outputTokens: number; unknownUsageCount: number; estimatedCostUsd: number | null;
  unavailableCostCount: number; averageLatencyMs: number; providerErrors: number; noResults: number;
  daily: DailyMetric[];
}

@Component({
  selector: 'bo-ai-metrics-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [RouterLink, IconComponent, PageHeaderComponent, StateComponent, CurrencyPipe],
  template: `
    <bo-page-header title="Métricas da IA" subtitle="Acompanhe consumo, limites e desempenho do copiloto e do assistente público." />
    @if (ctx.selected(); as restaurant) {
      @if (!ctx.canEditProfile()) {
        <bo-state kind="forbidden" title="Métricas disponíveis para proprietário e gerentes"
          [text]="'Seu papel em ' + restaurant.restaurantName + ' é Equipe. Somente proprietários e gerentes podem consultar as métricas de IA.'" />
      } @else {
        <div class="mx-toolbar">
          <span>Restaurante: <strong>{{ restaurant.restaurantName }}</strong></span>
          <div class="mx-period">
            <a routerLink="/app/assistente-ia" class="d-btn d-btn-ghost d-btn-sm"><bo-icon name="sparkles" [size]="15" /> Copiloto</a>
            <button type="button" [class.active]="days()===7" (click)="setDays(7)">7 dias</button>
            <button type="button" [class.active]="days()===30" (click)="setDays(30)">30 dias</button>
            <button type="button" class="mx-refresh" (click)="load()" [disabled]="loading()" aria-label="Atualizar métricas">
              <bo-icon name="refresh" [size]="15" [spin]="loading()" />
            </button>
          </div>
        </div>
        @if (loading() && !data()) {
          <div class="d-card"><p class="d-card-text">Carregando métricas...</p></div>
        } @else if (error()) {
          <div class="d-card" role="alert">
            <p class="d-card-text">{{ error() }}</p>
            <button type="button" class="d-btn d-btn-secondary" (click)="load()">Tentar novamente</button>
          </div>
        } @else if (data(); as m) {
          <section class="mx-grid">
            <article class="d-card mx-card">
              <span>Interações no período</span>
              <strong>{{ m.interactions }}</strong>
              <small>Últimos {{ m.days }} dias</small>
            </article>
            <article class="d-card mx-card">
              <span>Consumo hoje</span>
              <strong>{{ m.consumedToday }} <small>/ {{ m.dailyLimit }}</small></strong>
              <div class="mx-progress"><i [style.width.%]="quotaPercent()"></i></div>
              <small>{{ remainingToday(m) }} interações restantes</small>
            </article>
            <article class="d-card mx-card" data-metric="tokens">
              <span>Tokens utilizados</span>
              @if (hasOnlyUnknownUsage(m)) {
                <strong>Desconhecido</strong>
                <small>{{ m.unknownUsageCount }} tentativa(s) sem metadados de uso</small>
              } @else {
                <strong>{{ (m.inputTokens + m.outputTokens).toLocaleString('pt-BR') }}</strong>
                <small>{{ m.inputTokens.toLocaleString('pt-BR') }} entrada · {{ m.outputTokens.toLocaleString('pt-BR') }} saída@if (m.unknownUsageCount > 0) { · {{ m.unknownUsageCount }} uso(s) desconhecido(s) }</small>
              }
            </article>
            <article class="d-card mx-card" data-metric="cost">
              <span>Custo estimado</span>
              @if (m.estimatedCostUsd === null || (m.unavailableCostCount > 0 && m.estimatedCostUsd === 0)) {
                <strong>Indisponível</strong>
                <small>{{ m.unavailableCostCount }} estimativa(s) indisponível(is)</small>
              } @else {
                <strong>{{ m.estimatedCostUsd | currency:'USD':'symbol':'1.4-6':'en-US' }}</strong>
                <small>@if (m.unavailableCostCount > 0) { Parcial · {{ m.unavailableCostCount }} estimativa(s) indisponível(is) } @else { Estimativa em USD }</small>
              }
            </article>
            <article class="d-card mx-card">
              <span>Latência média</span>
              <strong>{{ m.averageLatencyMs }} <small>ms</small></strong>
              <small>Tempo médio de resposta</small>
            </article>
            <article class="d-card mx-card">
              <span>Erros do provedor</span>
              <strong>{{ m.providerErrors }}</strong>
              <small>{{ m.noResults }} respostas sem resultado</small>
            </article>
          </section>
          <section class="d-card mx-chart">
            <div class="d-card-head"><span class="d-card-icon"><bo-icon name="layers" [size]="18" /></span><h2>Interações por dia</h2></div>
            @if (m.daily.length === 0) {
              <p class="d-card-text">Ainda não há interações registradas neste período.</p>
            } @else {
              <div class="mx-bars">
                @for (item of m.daily; track item.date) {
                  <div class="mx-bar-col"><strong>{{ item.interactions }}</strong><div class="mx-bar-track"><i [style.height.%]="barHeight(item.interactions, m.daily)"></i></div><small>{{ item.date.slice(5) }}</small></div>
                }
              </div>
            }
          </section>
          <p class="mx-note">As métricas são agregadas por restaurante e incluem interações do assistente público e do copiloto do dashboard. Quando o provedor não informa tokens ou quando as tarifas não estão configuradas, os indicadores aparecem como desconhecidos ou indisponíveis — nunca como zero fictício. Conversas não são armazenadas.</p>
        }
      }
    } @else {
      <div class="d-card"><p class="d-card-text">Selecione um restaurante para consultar as métricas.</p></div>
    }
  `,
  styles: [`
    .mx-toolbar{display:flex;justify-content:space-between;align-items:center;gap:12px;margin:18px 0;color:var(--d-muted);font-size:13px}.mx-toolbar strong{color:var(--d-ink)}
    .mx-period{display:flex;align-items:center;gap:5px}.mx-period button{border:1px solid var(--d-border);background:var(--d-surface);border-radius:8px;padding:7px 11px;color:var(--d-ink-2);cursor:pointer}.mx-period button.active{background:var(--d-primary);border-color:var(--d-primary);color:white}.mx-period .mx-refresh{display:grid;place-items:center}
    .mx-grid{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:14px}.mx-card{display:flex;flex-direction:column;gap:9px}.mx-card>span{font-size:12px;color:var(--d-muted)}.mx-card>strong{font-size:27px;line-height:1.2;color:var(--d-ink);font-weight:700}.mx-card>strong small{font-size:14px;color:var(--d-muted);font-weight:500}.mx-card>small{font-size:11px;color:var(--d-muted)}
    .mx-progress{height:6px;border-radius:9px;background:var(--d-cream);overflow:hidden}.mx-progress i{display:block;height:100%;background:var(--d-primary);border-radius:9px}
    .mx-chart{margin-top:16px}.mx-bars{height:210px;display:flex;align-items:flex-end;gap:clamp(5px,2vw,18px);padding:18px 4px 0;overflow-x:auto}.mx-bar-col{flex:1;min-width:28px;height:100%;display:flex;flex-direction:column;align-items:center;justify-content:flex-end;gap:6px}.mx-bar-col strong{font-size:10px;color:var(--d-muted)}.mx-bar-track{height:150px;width:min(100%,34px);display:flex;align-items:flex-end;background:var(--d-cream);border-radius:6px 6px 2px 2px;overflow:hidden}.mx-bar-track i{display:block;width:100%;min-height:2px;background:var(--d-primary);border-radius:6px 6px 0 0}.mx-bar-col small{font-size:10px;color:var(--d-muted)}
    .mx-note{margin-top:14px;color:var(--d-muted);font-size:11px;line-height:1.55}
    @media(max-width:850px){.mx-grid{grid-template-columns:repeat(2,minmax(0,1fr))}}@media(max-width:520px){.mx-grid{grid-template-columns:1fr 1fr}.mx-card{padding:13px}.mx-card>strong{font-size:22px}.mx-toolbar{align-items:flex-start;flex-direction:column}}
  `]
})
export class AiMetricsPage {
  protected readonly ctx = inject(RestaurantContext);
  private readonly http = inject(HttpClient);
  protected readonly data = signal<DashboardAiMetrics | null>(null);
  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly days = signal(7);
  protected readonly quotaPercent = computed(() => {
    const m = this.data();
    return m ? Math.min(100, m.consumedToday / Math.max(1, m.dailyLimit) * 100) : 0;
  });

  private activeSub?: Subscription;
  private lastRestaurantId: string | null = null;

  constructor() {
    effect(() => {
      const id = this.ctx.selected()?.restaurantId ?? null;
      const canEdit = this.ctx.canEditProfile();
      this.days();
      untracked(() => {
        if (id !== this.lastRestaurantId) {
          this.activeSub?.unsubscribe();
          this.activeSub = undefined;
          this.data.set(null);
          this.error.set('');
          this.lastRestaurantId = id;
        }
        if (id && canEdit) {
          this.load();
        }
      });
    });

    inject(DestroyRef).onDestroy(() => this.activeSub?.unsubscribe());
  }

  protected setDays(value: number): void { this.days.set(value); }

  protected remainingToday(m: DashboardAiMetrics): number {
    return Math.max(0, m.dailyLimit - m.consumedToday);
  }

  protected hasOnlyUnknownUsage(m: DashboardAiMetrics): boolean {
    return m.inputTokens === 0 && m.outputTokens === 0 && m.unknownUsageCount > 0;
  }

  protected barHeight(value: number, rows: DailyMetric[]): number {
    return Math.max(2, value / Math.max(1, ...rows.map(row => row.interactions)) * 100);
  }

  protected load(): void {
    const id = this.ctx.selected()?.restaurantId;
    if (!id || !this.ctx.canEditProfile()) return;
    this.loading.set(true);
    this.error.set('');
    this.activeSub?.unsubscribe();
    this.activeSub = this.http.get<DashboardAiMetrics>(`${API_URL}/api/v1/restaurants/${id}/assistant/dashboard/metrics?days=${this.days()}`)
      .subscribe({
        next: result => {
          if (id !== this.ctx.selected()?.restaurantId) return;
          this.data.set(result);
          this.loading.set(false);
        },
        error: err => {
          if (id !== this.ctx.selected()?.restaurantId) return;
          this.data.set(null);
          this.error.set(describeCopilotError(err, 'Não foi possível carregar as métricas.'));
          this.loading.set(false);
        }
      });
  }
}
