import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, DestroyRef, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Subscription } from 'rxjs';
import { API_URL } from '../../auth.service';
import { IconComponent } from '../../shared/icon.component';
import { RestaurantContext } from '../restaurant-context.service';
import { PageHeaderComponent, StateComponent } from '../ui/ui.components';

interface ChatMessage { role: 'assistant' | 'user'; text: string; }
interface AvailabilityPreview { productId: string; productName: string; priceInCents: number; currentAvailability: 'AVAILABLE' | 'UNAVAILABLE'; requestedAvailability: 'AVAILABLE' | 'UNAVAILABLE'; alreadyInRequestedState: boolean; }
interface CommercialDetailsPreview { productId: string; productName: string; currentPriceInCents: number; currentDescription: string | null; requestedPriceInCents: number; requestedDescription: string | null; }

const INITIAL_GREETING: ChatMessage = {
  role: 'assistant',
  text: 'Olá! Sou o copiloto do Boraê. Posso ajudar com ideias, organização, atendimento, cardápio, divulgação e gestão do restaurante. O que você gostaria de resolver hoje?'
};

@Component({
  selector: 'bo-dashboard-assistant-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, RouterLink, IconComponent, PageHeaderComponent, StateComponent],
  template: `
    <bo-page-header title="Copiloto do restaurante"
      subtitle="Converse com o Boraê para tirar dúvidas e pensar nos próximos passos do seu negócio." />
    @if (ctx.selected(); as restaurant) {
      @if (!ctx.canEditProfile()) {
        <bo-state kind="forbidden" title="Copiloto disponível para proprietário e gerentes"
          [text]="'Seu papel em ' + restaurant.restaurantName + ' é Equipe. Somente proprietários e gerentes podem acessar o copiloto de gestão.'" />
      } @else {
        <section class="ai-layout">
          <div class="ai-intro">
            <div class="ai-orb"><bo-icon name="sparkles" [size]="24" /></div>
            <div><strong>{{ restaurant.restaurantName }}</strong><p>Perfil público, cardápios, produtos, ingredientes, preços e horários cadastrados</p></div>
            <div class="ai-intro-actions">
              <span class="ai-model">Gemini Flash-Lite</span>
              <a routerLink="/app/metricas-ia" class="d-btn d-btn-ghost d-btn-sm">
                <bo-icon name="layers" [size]="15" /> Métricas
              </a>
              <button type="button" class="d-btn d-btn-secondary d-btn-sm" (click)="startNewConversation()"
                [disabled]="!canResetConversation()" aria-label="Iniciar nova conversa">
                <bo-icon name="refresh" [size]="15" /> Nova conversa
              </button>
            </div>
          </div>
          <div class="ai-chat" aria-live="polite">
            @for (message of messages(); track $index) {
              <article class="ai-message" [class.ai-user]="message.role === 'user'">
                <span class="ai-avatar"><bo-icon [name]="message.role === 'assistant' ? 'sparkles' : 'user'" [size]="16" /></span>
                <p>{{ message.text }}</p>
              </article>
            }
            @if (busy()) {
              <article class="ai-message"><span class="ai-avatar"><bo-icon name="sparkles" [size]="16" /></span><p class="ai-thinking">Analisando sua pergunta...</p></article>
            }
            @if (error()) { <p class="ai-error" role="alert">{{ error() }}</p> }
            @if (messages().length === 1 && !busy()) {
              <div class="ai-suggestions">
                <button type="button" [disabled]="busy()" (click)="useSuggestion('Analise meu cardápio e sugira melhorias com base nos produtos cadastrados.')">Analisar meu cardápio</button>
                <button type="button" [disabled]="busy()" (click)="useSuggestion('Me dê ideias de divulgação para atrair novos clientes.')">Ideias de divulgação</button>
                <button type="button" [disabled]="busy()" (click)="useSuggestion('Quais produtos estão indisponíveis e como posso organizar melhor meu cardápio?')">Disponibilidade dos produtos</button>
              </div>
            }
          </div>
          <form class="ai-composer" (ngSubmit)="send()">
            <textarea name="message" [ngModel]="draft()" (ngModelChange)="draft.set($event)" rows="2" maxlength="1500"
              placeholder="Pergunte sobre gestão, cardápio, atendimento, divulgação..." [disabled]="busy()"
              aria-label="Mensagem para o assistente"></textarea>
            <button class="d-btn d-btn-primary" type="submit" [disabled]="busy() || !draft().trim()">
              <bo-icon [name]="busy() ? 'loader' : 'arrow-right'" [size]="17" [spin]="busy()" /> {{ busy() ? 'Enviando...' : 'Enviar' }}
            </button>
          </form>
          <section class="ai-actions">
            <h3>Ações do cardápio</h3>
            <p>Prepare uma alteração de disponibilidade e revise os dados antes de confirmar. O copiloto não altera nada automaticamente.</p>
            <form class="ai-action-form" (ngSubmit)="previewAvailability()">
              <input name="productName" [(ngModel)]="actionProductName" maxlength="160" placeholder="Nome exato do produto" aria-label="Nome exato do produto" required />
              <select name="targetAvailability" [(ngModel)]="actionTargetAvailability" aria-label="Nova disponibilidade">
                <option value="UNAVAILABLE">Marcar indisponível</option>
                <option value="AVAILABLE">Marcar disponível</option>
              </select>
              <button class="d-btn" type="submit" [disabled]="actionBusy() || !actionProductName.trim()">Gerar prévia</button>
            </form>
            @if (actionPreview(); as preview) {
              <div class="ai-action-preview">
                <strong>{{ preview.productName }}</strong>
                <span>De {{ availabilityLabel(preview.currentAvailability) }} para {{ availabilityLabel(preview.requestedAvailability) }}</span>
                @if (preview.alreadyInRequestedState) { <p>O produto já está nesse estado. Nenhuma alteração é necessária.</p> }
                @else { <p>Confirme somente se essa alteração estiver correta.</p><button class="d-btn d-btn-primary" type="button" [disabled]="actionBusy()" (click)="confirmAvailability()">Confirmar alteração</button> }
              </div>
            }
            @if (actionError()) { <p class="ai-error" role="alert">{{ actionError() }}</p> }
            @if (actionSuccess()) { <p class="ai-action-success" role="status">{{ actionSuccess() }}</p> }
          </section>
          <section class="ai-actions">
            <h3>Editar preço e descrição</h3>
            <p>Informe o nome exato do produto, o novo preço em reais e a descrição desejada. Nada será salvo antes da confirmação.</p>
            <form class="ai-action-form" (ngSubmit)="previewCommercialDetails()">
              <input name="commercialProductName" [(ngModel)]="commercialProductName" maxlength="160" placeholder="Nome exato do produto" aria-label="Produto para edição" required />
              <input name="commercialPrice" [(ngModel)]="commercialPrice" type="number" min="0" step="0.01" placeholder="Novo preço (R$)" aria-label="Novo preço em reais" required />
              <textarea name="commercialDescription" [(ngModel)]="commercialDescription" maxlength="1000" rows="2" placeholder="Nova descrição (opcional)" aria-label="Nova descrição"></textarea>
              <button class="d-btn" type="submit" [disabled]="commercialBusy() || !commercialProductName.trim() || commercialPrice === '' || !isValidPrice(commercialPrice)">Gerar prévia</button>
            </form>
            @if (commercialPreview(); as preview) {
              <div class="ai-action-preview">
                <strong>{{ preview.productName }}</strong>
                <span>Preço: {{ formatPrice(preview.currentPriceInCents) }} → {{ formatPrice(preview.requestedPriceInCents) }}</span>
                <p>Descrição atual: {{ preview.currentDescription || 'Sem descrição' }}</p>
                <p>Nova descrição: {{ preview.requestedDescription || 'Sem descrição' }}</p>
                <button class="d-btn d-btn-primary" type="button" [disabled]="commercialBusy() || !commercialHasChanges(preview)" (click)="confirmCommercialDetails()">Confirmar edição</button>
              </div>
            }
            @if (commercialError()) { <p class="ai-error" role="alert">{{ commercialError() }}</p> }
            @if (commercialSuccess()) { <p class="ai-action-success" role="status">{{ commercialSuccess() }}</p> }
          </section>
          <p class="ai-disclaimer">O copiloto consulta apenas os dados gastronômicos cadastrados do restaurante (nome, descrição pública, categoria, cardápios, produtos e horários). Não envie senhas, dados de pagamento ou informações pessoais de clientes. As conversas ficam somente nesta sessão da tela e não são armazenadas pelo Boraê.</p>
        </section>
      }
    } @else {
      <div class="d-card"><p class="d-card-text">Selecione ou cadastre um restaurante para utilizar o copiloto.</p></div>
    }
  `,
  styles: [`
    .ai-layout{max-width:900px;margin:18px auto 0;border:1px solid var(--d-border);border-radius:18px;background:var(--d-surface);overflow:hidden}
    .ai-intro{display:flex;flex-wrap:wrap;align-items:center;gap:12px;padding:18px 22px;border-bottom:1px solid var(--d-border);background:var(--d-cream)}
    .ai-orb,.ai-avatar{display:grid;place-items:center;width:42px;height:42px;flex:0 0 42px;border-radius:50%;background:var(--d-primary-soft);color:var(--d-primary)}
    .ai-intro strong{display:block;color:var(--d-ink)}.ai-intro p{margin:3px 0 0;color:var(--d-muted);font-size:12px}
    .ai-intro-actions{margin-left:auto;display:flex;flex-wrap:wrap;align-items:center;gap:8px}
    .ai-model{color:var(--d-muted);font-size:12px}
    .ai-chat{min-height:340px;max-height:560px;overflow:auto;padding:22px;display:flex;flex-direction:column;gap:18px}
    .ai-message{display:flex;align-items:flex-start;gap:10px;max-width:88%}.ai-message p{margin:0;padding:12px 15px;border-radius:4px 14px 14px 14px;background:var(--d-cream);color:var(--d-ink-2);white-space:pre-wrap;line-height:1.55}
    .ai-message.ai-user{align-self:flex-end;flex-direction:row-reverse}.ai-message.ai-user p{background:var(--d-primary);color:white;border-radius:14px 4px 14px 14px}
    .ai-avatar{width:32px;height:32px;flex-basis:32px}.ai-user .ai-avatar{background:var(--d-cream);color:var(--d-ink-2)}
    .ai-thinking{color:var(--d-muted)!important;font-style:italic}.ai-error{color:var(--d-danger,#b42318);font-size:13px}
    .ai-suggestions{display:flex;flex-wrap:wrap;gap:8px;margin-left:42px}.ai-suggestions button{border:1px solid var(--d-border);border-radius:20px;padding:8px 12px;background:var(--d-surface);color:var(--d-ink-2);cursor:pointer;font-size:12px}
    .ai-composer{display:flex;align-items:flex-end;gap:10px;padding:14px 18px;border-top:1px solid var(--d-border)}.ai-composer textarea{flex:1;resize:vertical;min-height:48px;max-height:140px;border:1px solid var(--d-border);border-radius:12px;padding:12px;background:var(--d-surface);color:var(--d-ink);font:inherit}
    .ai-actions{padding:18px 20px;border-top:1px solid var(--d-border);background:var(--d-surface)}.ai-actions h3{margin:0 0 5px;color:var(--d-ink);font-size:14px}.ai-actions>p{margin:0 0 12px;color:var(--d-muted);font-size:12px;line-height:1.5}
    .ai-action-form{display:flex;flex-wrap:wrap;gap:8px}.ai-action-form input,.ai-action-form select{min-width:160px;flex:1;border:1px solid var(--d-border);border-radius:10px;padding:10px;background:var(--d-surface);color:var(--d-ink);font:inherit;font-size:13px}
    .ai-action-preview{display:flex;flex-wrap:wrap;align-items:center;gap:10px;margin-top:12px;padding:12px;border:1px solid var(--d-border);border-radius:12px;background:var(--d-cream);font-size:12px}.ai-action-preview strong{color:var(--d-ink)}.ai-action-preview span{color:var(--d-ink-2)}.ai-action-preview p{flex-basis:100%;margin:0;color:var(--d-muted)}.ai-action-success{color:var(--d-success,#16803c);font-size:12px}
    .ai-action-form textarea{flex-basis:100%;resize:vertical;min-height:54px;border:1px solid var(--d-border);border-radius:10px;padding:10px;background:var(--d-surface);color:var(--d-ink);font:inherit;font-size:13px}
    .ai-disclaimer{margin:0;padding:0 20px 16px;color:var(--d-muted);font-size:11px;line-height:1.5}
    @media(max-width:600px){.ai-model{display:none}.ai-chat{min-height:300px;padding:14px}.ai-composer{padding:12px}.ai-message{max-width:96%}}
  `]
})
export class DashboardAssistantPage {
  protected readonly ctx = inject(RestaurantContext);
  private readonly http = inject(HttpClient);
  protected readonly messages = signal<ChatMessage[]>([INITIAL_GREETING]);
  protected readonly busy = signal(false);
  protected readonly error = signal('');
  protected readonly draft = signal('');
  protected actionProductName = '';
  protected actionTargetAvailability: 'AVAILABLE' | 'UNAVAILABLE' = 'UNAVAILABLE';
  protected readonly actionPreview = signal<AvailabilityPreview | null>(null);
  protected readonly actionBusy = signal(false);
  protected readonly actionError = signal('');
  protected readonly actionSuccess = signal('');
  protected commercialProductName = '';
  protected commercialPrice = '';
  protected commercialDescription = '';
  protected readonly commercialPreview = signal<CommercialDetailsPreview | null>(null);
  protected readonly commercialBusy = signal(false);
  protected readonly commercialError = signal('');
  protected readonly commercialSuccess = signal('');
  protected readonly restaurantId = computed(() => this.ctx.selected()?.restaurantId ?? null);
  protected readonly canResetConversation = computed(() => !this.busy() && (this.messages().length > 1 || !!this.error() || !!this.draft().trim()));

  private activeChatSub?: Subscription;
  private activeActionSub?: Subscription;
  private activeCommercialSub?: Subscription;
  private lastRestaurantId: string | null = null;

  constructor() {
    effect(() => {
      const currentId = this.restaurantId();
      untracked(() => {
        if (this.lastRestaurantId !== null && currentId !== this.lastRestaurantId) {
          this.resetAllForContextChange();
        }
        this.lastRestaurantId = currentId;
      });
    });

    inject(DestroyRef).onDestroy(() => this.cancelPendingRequests());
  }

  protected startNewConversation(): void {
    this.activeChatSub?.unsubscribe();
    this.activeChatSub = undefined;
    this.messages.set([INITIAL_GREETING]);
    this.draft.set('');
    this.error.set('');
    this.busy.set(false);
  }

  protected availabilityLabel(value: 'AVAILABLE' | 'UNAVAILABLE'): string {
    return value === 'AVAILABLE' ? 'Disponível' : 'Indisponível';
  }

  protected previewAvailability(): void {
    const restaurantId = this.restaurantId();
    const productName = this.actionProductName.trim();
    if (!restaurantId || !productName || this.actionBusy()) return;
    this.actionBusy.set(true);
    this.actionError.set('');
    this.actionSuccess.set('');
    this.actionPreview.set(null);
    this.activeActionSub?.unsubscribe();
    this.activeActionSub = this.http.post<AvailabilityPreview>(
      API_URL + '/api/v1/restaurants/' + restaurantId + '/assistant/dashboard/actions/product-availability/preview',
      { productName, targetAvailability: this.actionTargetAvailability }
    ).subscribe({
      next: preview => {
        if (restaurantId !== this.restaurantId()) return;
        this.actionPreview.set(preview);
        this.actionBusy.set(false);
      },
      error: err => {
        if (restaurantId !== this.restaurantId()) return;
        this.actionError.set(describeCopilotError(err, 'Não foi possível gerar a prévia.'));
        this.actionBusy.set(false);
      }
    });
  }

  protected confirmAvailability(): void {
    const restaurantId = this.restaurantId();
    const preview = this.actionPreview();
    if (!restaurantId || !preview || preview.alreadyInRequestedState || this.actionBusy()) return;
    this.actionBusy.set(true);
    this.actionError.set('');
    this.actionSuccess.set('');
    this.activeActionSub?.unsubscribe();
    this.activeActionSub = this.http.post<AvailabilityPreview>(
      API_URL + '/api/v1/restaurants/' + restaurantId + '/assistant/dashboard/actions/product-availability/confirm',
      { productName: preview.productName, expectedCurrentAvailability: preview.currentAvailability,
        targetAvailability: preview.requestedAvailability }
    ).subscribe({
      next: result => {
        if (restaurantId !== this.restaurantId()) return;
        this.actionPreview.set(null);
        this.actionProductName = '';
        this.actionSuccess.set(result.productName + ': disponibilidade atualizada para ' + this.availabilityLabel(result.requestedAvailability).toLowerCase() + '.');
        this.actionBusy.set(false);
      },
      error: err => {
        if (restaurantId !== this.restaurantId()) return;
        this.actionError.set(describeCopilotError(err, 'A alteração não foi confirmada. Gere uma nova prévia.'));
        this.actionBusy.set(false);
      }
    });
  }

  protected isValidPrice(value: string): boolean {
    const amount = Number(value);
    return Number.isFinite(amount) && amount >= 0 && Math.round(amount * 100) <= Number.MAX_SAFE_INTEGER;
  }

  protected formatPrice(cents: number): string {
    return new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' }).format(cents / 100);
  }

  protected commercialHasChanges(preview: CommercialDetailsPreview): boolean {
    return preview.currentPriceInCents !== preview.requestedPriceInCents
      || (preview.currentDescription ?? '') !== (preview.requestedDescription ?? '');
  }

  protected previewCommercialDetails(): void {
    const restaurantId = this.restaurantId();
    const productName = this.commercialProductName.trim();
    if (!restaurantId || !productName || !this.isValidPrice(this.commercialPrice) || this.commercialBusy()) return;
    const requestedPriceInCents = Math.round(Number(this.commercialPrice) * 100);
    this.commercialBusy.set(true);
    this.commercialError.set('');
    this.commercialSuccess.set('');
    this.commercialPreview.set(null);
    this.activeCommercialSub?.unsubscribe();
    this.activeCommercialSub = this.http.post<CommercialDetailsPreview>(
      API_URL + '/api/v1/restaurants/' + restaurantId + '/assistant/dashboard/actions/product-commercial-details/preview',
      { productName, requestedPriceInCents, requestedDescription: this.commercialDescription }
    ).subscribe({
      next: preview => {
        if (restaurantId !== this.restaurantId()) return;
        this.commercialPreview.set(preview);
        this.commercialBusy.set(false);
      },
      error: err => {
        if (restaurantId !== this.restaurantId()) return;
        this.commercialError.set(describeCopilotError(err, 'Não foi possível gerar a prévia.'));
        this.commercialBusy.set(false);
      }
    });
  }

  protected confirmCommercialDetails(): void {
    const restaurantId = this.restaurantId();
    const preview = this.commercialPreview();
    if (!restaurantId || !preview || !this.commercialHasChanges(preview) || this.commercialBusy()) return;
    this.commercialBusy.set(true);
    this.commercialError.set('');
    this.commercialSuccess.set('');
    this.activeCommercialSub?.unsubscribe();
    this.activeCommercialSub = this.http.post<CommercialDetailsPreview>(
      API_URL + '/api/v1/restaurants/' + restaurantId + '/assistant/dashboard/actions/product-commercial-details/confirm',
      {
        productName: preview.productName,
        expectedPriceInCents: preview.currentPriceInCents,
        expectedDescription: preview.currentDescription,
        requestedPriceInCents: preview.requestedPriceInCents,
        requestedDescription: preview.requestedDescription
      }
    ).subscribe({
      next: result => {
        if (restaurantId !== this.restaurantId()) return;
        this.commercialPreview.set(null);
        this.commercialProductName = '';
        this.commercialPrice = '';
        this.commercialDescription = '';
        this.commercialSuccess.set(result.productName + ': preço e descrição atualizados.');
        this.commercialBusy.set(false);
      },
      error: err => {
        if (restaurantId !== this.restaurantId()) return;
        this.commercialError.set(describeCopilotError(err, 'Os dados mudaram desde a prévia. Gere uma nova prévia.'));
        this.commercialBusy.set(false);
      }
    });
  }

  protected useSuggestion(value: string): void {
    if (this.busy()) return;
    this.draft.set(value);
    this.send();
  }

  protected send(): void {
    const message = this.draft().trim();
    const restaurantId = this.restaurantId();
    if (!message || !restaurantId || this.busy()) return;
    this.messages.update(items => [...items, { role: 'user', text: message }]);
    this.draft.set('');
    this.error.set('');
    this.busy.set(true);
    this.activeChatSub?.unsubscribe();
    this.activeChatSub = this.http.post<{ answer: string; remainingRestaurant: number }>(
      `${API_URL}/api/v1/restaurants/${restaurantId}/assistant/dashboard/interactions`, { message }
    ).subscribe({
      next: response => {
        if (restaurantId !== this.restaurantId()) return;
        const answer = (response?.answer ?? '').trim();
        if (!answer) {
          this.error.set('O copiloto retornou uma resposta vazia. Tente reformular sua pergunta.');
        } else {
          this.messages.update(items => [...items, { role: 'assistant', text: answer }]);
        }
        this.busy.set(false);
      },
      error: err => {
        if (restaurantId !== this.restaurantId()) return;
        this.error.set(describeCopilotError(err, 'Não foi possível obter uma resposta agora. Tente novamente.'));
        this.busy.set(false);
      }
    });
  }

  private resetAllForContextChange(): void {
    this.cancelPendingRequests();
    this.messages.set([INITIAL_GREETING]);
    this.draft.set('');
    this.busy.set(false);
    this.error.set('');
    this.actionProductName = '';
    this.actionTargetAvailability = 'UNAVAILABLE';
    this.actionPreview.set(null);
    this.actionBusy.set(false);
    this.actionError.set('');
    this.actionSuccess.set('');
    this.commercialProductName = '';
    this.commercialPrice = '';
    this.commercialDescription = '';
    this.commercialPreview.set(null);
    this.commercialBusy.set(false);
    this.commercialError.set('');
    this.commercialSuccess.set('');
  }

  private cancelPendingRequests(): void {
    this.activeChatSub?.unsubscribe();
    this.activeActionSub?.unsubscribe();
    this.activeCommercialSub?.unsubscribe();
    this.activeChatSub = undefined;
    this.activeActionSub = undefined;
    this.activeCommercialSub = undefined;
  }
}

export function describeCopilotError(error: unknown, fallback: string): string {
  const status = error instanceof HttpErrorResponse
    ? error.status
    : typeof (error as { status?: unknown })?.status === 'number'
      ? (error as { status: number }).status
      : -1;
  const rawBody = error instanceof HttpErrorResponse ? error.error : (error as { error?: { message?: unknown } })?.error;
  const apiMessage = typeof rawBody?.message === 'string' && rawBody.message.trim() ? rawBody.message.trim() : null;

  if (status === 0) {
    return 'Não foi possível conectar ao servidor. Verifique sua conexão e tente novamente.';
  }
  if (status === 401) {
    return 'Sua sessão expirou. Faça login novamente para continuar.';
  }
  if (status === 403) {
    return apiMessage ?? 'Seu papel neste restaurante não permite acessar este recurso. Somente proprietários e gerentes têm acesso.';
  }
  if (status === 429) {
    return apiMessage ?? 'O limite de solicitações ou interações diárias foi atingido. Aguarde antes de tentar novamente.';
  }
  if (status === 503) {
    return apiMessage ?? 'O assistente está temporariamente indisponível. Tente novamente em instantes.';
  }
  return apiMessage ?? fallback;
}
