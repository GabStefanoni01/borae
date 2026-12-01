import { ChangeDetectionStrategy, Component, effect, inject, signal } from '@angular/core';
import { IconComponent } from '../../shared/icon.component';
import { RestaurantContext } from '../restaurant-context.service';
import { StateComponent } from '../ui/ui.components';
import { RestaurantAuditEvent, RestaurantProfileService, profileErrorMessage } from './restaurant-profile.service';

const AUDIT_PAGE_SIZE = 20;

@Component({
  selector: 'bo-audit-page',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [IconComponent, StateComponent],
  template: `
    @if (loading()) {
      <bo-state kind="loading" [compact]="true" title="Carregando histórico" />
    } @else if (error()) {
      <bo-state kind="error" [compact]="true" title="Não foi possível carregar o histórico" [text]="error()">
        <button type="button" class="d-btn d-btn-secondary" (click)="load(page())">Tentar novamente</button>
      </bo-state>
    } @else if (!events().length) {
      <bo-state kind="empty" icon="clock" [compact]="true" title="Nenhuma alteração registrada" text="As próximas alterações de perfil, horários, publicação e imagens aparecerão aqui." />
    } @else {
      <section class="d-card">
        <div class="d-card-head">
          <span class="d-card-icon"><bo-icon name="clock" [size]="18" /></span>
          <h2>Histórico de alterações</h2>
          <span class="audit-count">{{ totalElements() }} eventos</span>
        </div>
        <p class="d-card-text">Registro das alterações feitas pela equipe. Por privacidade, o histórico mostra os campos alterados, mas não armazena os valores anteriores ou novos.</p>
        <ol class="audit-list">
          @for (event of events(); track event.id) {
            <li>
              <span class="audit-icon"><bo-icon [name]="iconFor(event.eventType)" [size]="16" /></span>
              <div class="audit-body">
                <strong>{{ labelFor(event.eventType) }}</strong>
                <p>{{ event.summary }}</p>
                <span>{{ event.actorName }} · {{ roleLabel(event.actorRole) }} · {{ date(event.createdAt) }}</span>
              </div>
            </li>
          }
        </ol>
        <footer class="audit-pagination">
          <span>Página {{ page() + 1 }} de {{ totalPages() }}</span>
          <div class="audit-pagination-actions">
            <button type="button" class="d-btn d-btn-secondary" [disabled]="!hasPrevious()" (click)="load(page() - 1)">Anterior</button>
            <button type="button" class="d-btn d-btn-secondary" [disabled]="!hasNext()" (click)="load(page() + 1)">Próxima</button>
          </div>
        </footer>
      </section>
    }
  `,
  styles: [`
    .audit-count{margin-left:auto;color:var(--d-muted);font-size:12px}
    .audit-list{list-style:none;margin:16px 0 0;padding:0;display:grid;gap:0}
    .audit-list li{display:flex;gap:12px;padding:14px 0;border-top:1px solid var(--d-border)}
    .audit-icon{display:grid;place-items:center;flex:0 0 34px;height:34px;border-radius:10px;background:var(--d-head);color:var(--d-primary)}
    .audit-body{min-width:0;display:grid;gap:4px}
    .audit-body strong{font-size:13.5px}
    .audit-body p{margin:0;color:var(--d-ink);font-size:13px}
    .audit-body span{color:var(--d-muted);font-size:11.5px}
    .audit-pagination{display:flex;align-items:center;justify-content:space-between;gap:12px;padding-top:16px;margin-top:8px;border-top:1px solid var(--d-border);color:var(--d-muted);font-size:12px}
    .audit-pagination-actions{display:flex;gap:8px}
    .audit-pagination button:disabled{opacity:.45;cursor:not-allowed}
    @media(max-width:480px){.audit-pagination{align-items:flex-start;flex-direction:column}.audit-pagination-actions{width:100%}.audit-pagination button{flex:1}}
  `]
})
export class AuditPage {
  private readonly context = inject(RestaurantContext);
  private readonly api = inject(RestaurantProfileService);
  protected readonly events = signal<RestaurantAuditEvent[]>([]);
  protected readonly loading = signal(false);
  protected readonly error = signal('');
  protected readonly page = signal(0);
  protected readonly totalPages = signal(0);
  protected readonly totalElements = signal(0);
  protected readonly hasNext = signal(false);
  protected readonly hasPrevious = signal(false);
  private requestSequence = 0;

  constructor() {
    effect(() => {
      this.context.selectedId();
      if (this.context.canEditProfile()) this.load(0);
      else {
        this.events.set([]);
        this.page.set(0);
        this.totalPages.set(0);
        this.totalElements.set(0);
      }
    });
  }

  protected load(page = 0): void {
    const id = this.context.selectedId();
    if (!id || page < 0) return;
    this.loading.set(true);
    this.error.set('');
    const requestSequence = ++this.requestSequence;
    this.api.getAudit(id, page, AUDIT_PAGE_SIZE).subscribe({
      next: result => {
        if (requestSequence !== this.requestSequence) return;
        this.events.set(result.content);
        this.page.set(result.page);
        this.totalPages.set(result.totalPages);
        this.totalElements.set(result.totalElements);
        this.hasNext.set(result.hasNext);
        this.hasPrevious.set(result.hasPrevious);
        this.loading.set(false);
      },
      error: error => {
        if (requestSequence !== this.requestSequence) return;
        this.error.set(profileErrorMessage(error, 'load'));
        this.loading.set(false);
      }
    });
  }

  protected date(value: string): string {
    return new Date(value).toLocaleString('pt-BR', { dateStyle: 'short', timeStyle: 'short' });
  }

  protected roleLabel(role: RestaurantAuditEvent['actorRole']): string {
    const labels: Record<RestaurantAuditEvent['actorRole'], string> = {
      OWNER: 'Proprietário',
      MANAGER: 'Gerente',
      STAFF: 'Colaborador',
      UNKNOWN: 'Papel não identificado'
    };
    return labels[role] ?? 'Papel não identificado';
  }

  protected labelFor(type: string): string {
    const labels: Record<string, string> = {
      PROFILE_UPDATED: 'Perfil atualizado',
      RESTAURANT_PUBLISHED: 'Restaurante publicado',
      RESTAURANT_UNPUBLISHED: 'Restaurante despublicado',
      BUSINESS_HOURS_UPDATED: 'Horários atualizados',
      LOGO_UPLOADED: 'Logo enviada',
      LOGO_DELETED: 'Logo removida',
      COVER_UPLOADED: 'Capa enviada',
      COVER_DELETED: 'Capa removida',
      PHOTO_UPLOADED: 'Foto adicionada',
      PHOTO_DELETED: 'Foto removida'
    };
    return labels[type] ?? 'Alteração no restaurante';
  }

  protected iconFor(type: string): 'globe' | 'clock' | 'image' | 'store' {
    if (type.includes('PUBLISHED')) return 'globe';
    if (type.includes('HOURS')) return 'clock';
    if (type.includes('LOGO') || type.includes('COVER') || type.includes('PHOTO')) return 'image';
    return 'store';
  }
}
