import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from './auth.service';
import { BrandLogoComponent } from './shared/brand-logo.component';
import { IconComponent } from './shared/icon.component';
import { ThemeToggleComponent } from './shared/theme-toggle.component';

@Component({
  selector: 'app-password-recovery-page',
  standalone: true,
  imports: [FormsModule, RouterLink, BrandLogoComponent, IconComponent, ThemeToggleComponent],
  template: `
    <main class="auth recovery">
      <aside class="showcase">
        <div class="showcase-top">
          <a routerLink="/" aria-label="Boraê — voltar ao início"><bo-brand-logo tone="dark" [size]="34" /></a>
          <a routerLink="/" class="back"><bo-icon name="arrow-left" [size]="16" /> Voltar ao site</a>
        </div>

        <div class="showcase-copy">
          <p class="eyebrow">Sua experiência continua</p>
          <h1>Boas experiências começam com <em>tranquilidade.</em></h1>
          <p class="lead">Sua conta protegida para você continuar descobrindo lugares, sabores e novas experiências com o Boraê.</p>
          <ul class="perks">
            <li><bo-icon name="shield-check" [size]="18" /> Seus dados protegidos</li>
            <li><bo-icon name="lock" [size]="18" /> Redefinição segura de senha</li>
            <li><bo-icon name="sparkles" [size]="18" /> Sua próxima descoberta espera por você</li>
          </ul>
        </div>

        <p class="showcase-foot">© 2026 Boraê · Uma nova forma de viver a gastronomia.</p>
      </aside>

      <section class="panel" aria-label="Recuperação de senha">
        <div class="panel-tools"><bo-theme-toggle /></div>
        <div class="card recovery-card">
          <a routerLink="/" class="mobile-brand" aria-label="Página inicial Boraê">
            <bo-brand-logo tone="auto" [size]="30" />
          </a>

          @if (requestMode && requestSent) {
            <div class="state-icon success-icon"><bo-icon name="mail" [size]="25" /></div>
            <p class="eyebrow">Confira seu e-mail</p>
            <h2>Seus próximos passos estão a caminho.</h2>
            <p class="copy">Se existir uma conta associada a esse endereço, enviaremos as instruções para redefinir sua senha. Confira também a caixa de spam.</p>
            <a class="btn btn-primary full action-link" routerLink="/auth">Voltar para entrar</a>
          } @else if (success) {
            <div class="state-icon success-icon"><bo-icon name="check" [size]="26" [strokeWidth]="2.5" /></div>
            <p class="eyebrow">Tudo certo</p>
            <h2>Senha atualizada!</h2>
            <p class="copy">Sua senha foi redefinida com sucesso. Agora você já pode entrar na sua conta com a nova senha.</p>
            <a class="btn btn-primary full action-link" routerLink="/auth">Ir para o login <bo-icon name="arrow-right" [size]="18" /></a>
          } @else if (requestMode) {
            <p class="eyebrow">Vamos resolver isso</p>
            <h2>Esqueceu sua senha?</h2>
            <p class="copy">Informe o e-mail usado na sua conta. Enviaremos um link para você criar uma nova senha.</p>
            <form (ngSubmit)="request()" #requestForm="ngForm" novalidate>
              <div>
                <label for="email">E-mail da sua conta</label>
                <div class="field">
                  <bo-icon name="mail" [size]="18" />
                  <input id="email" name="email" type="email" [(ngModel)]="email" placeholder="voce@email.com" autocomplete="email" maxlength="255" required email>
                </div>
              </div>
              @if (error) {
                <div class="error" role="alert"><bo-icon name="alert" [size]="18" /> <span>{{ error }}</span></div>
              }
              <button class="btn btn-primary full" type="submit" [disabled]="loading || !requestForm.valid" [attr.aria-busy]="loading">
                @if (loading) { <bo-icon name="loader" [size]="18" [spin]="true" /> Enviando... }
                @else { Enviar link de recuperação <bo-icon name="arrow-right" [size]="18" /> }
              </button>
            </form>
          } @else if (token) {
            <p class="eyebrow">Quase lá</p>
            <h2>Crie uma nova senha.</h2>
            <p class="copy">Escolha uma senha forte para proteger sua conta Boraê.</p>

            <form (ngSubmit)="confirm()" #resetForm="ngForm" novalidate>
              <div>
                <label for="newPassword">Nova senha</label>
                <div class="field">
                  <bo-icon name="lock" [size]="18" />
                  <input id="newPassword" name="newPassword" [type]="showPassword ? 'text' : 'password'"
                    [(ngModel)]="newPassword" (ngModelChange)="clearFeedback()" placeholder="Digite sua nova senha"
                    autocomplete="new-password" minlength="8" required>
                  <button type="button" class="toggle" (click)="showPassword = !showPassword"
                    [attr.aria-label]="showPassword ? 'Ocultar senha' : 'Mostrar senha'" [attr.aria-pressed]="showPassword">
                    <bo-icon [name]="showPassword ? 'eye-off' : 'eye'" [size]="18" />
                  </button>
                </div>
                <div class="requirements" aria-live="polite">
                  <span [class.met]="hasMinLength"><bo-icon [name]="hasMinLength ? 'check-circle' : 'circle'" [size]="14" /> Pelo menos 8 caracteres</span>
                  <span [class.met]="hasValidByteLength"><bo-icon [name]="hasValidByteLength ? 'check-circle' : 'circle'" [size]="14" /> Até 72 bytes</span>
                </div>
              </div>

              <div>
                <label for="confirmPassword">Confirmar nova senha</label>
                <div class="field">
                  <bo-icon name="lock" [size]="18" />
                  <input id="confirmPassword" name="confirmPassword" [type]="showConfirmPassword ? 'text' : 'password'"
                    [(ngModel)]="confirmPassword" (ngModelChange)="clearFeedback()" placeholder="Digite a senha novamente"
                    autocomplete="new-password" required>
                  <button type="button" class="toggle" (click)="showConfirmPassword = !showConfirmPassword"
                    [attr.aria-label]="showConfirmPassword ? 'Ocultar confirmação' : 'Mostrar confirmação'" [attr.aria-pressed]="showConfirmPassword">
                    <bo-icon [name]="showConfirmPassword ? 'eye-off' : 'eye'" [size]="18" />
                  </button>
                </div>
                @if (confirmPassword && !passwordsMatch) {
                  <p class="field-hint invalid-hint">As senhas não coincidem.</p>
                }
              </div>

              @if (error) {
                <div class="error" role="alert"><bo-icon name="alert" [size]="18" /> <span>{{ error }}</span></div>
              }

              <button class="btn btn-primary full" type="submit"
                [disabled]="loading || !resetForm.valid || !hasValidPassword || !passwordsMatch" [attr.aria-busy]="loading">
                @if (loading) {
                  <bo-icon name="loader" [size]="18" [spin]="true" /> Atualizando senha...
                } @else {
                  Redefinir minha senha <bo-icon class="btn-arrow" name="arrow-right" [size]="18" />
                }
              </button>
            </form>
            <p class="legal">Por segurança, este link é válido por tempo limitado e pode ser usado uma única vez.</p>
          } @else {
            <div class="state-icon warning-icon"><bo-icon name="alert" [size]="25" /></div>
            <p class="eyebrow">Link necessário</p>
            <h2>Vamos recuperar seu acesso.</h2>
            <p class="copy">Para criar uma nova senha, abra o link enviado ao seu e-mail. Se ele expirou, solicite uma nova recuperação.</p>
            <a class="btn btn-primary full action-link" routerLink="/recuperar-senha">Solicitar novo link <bo-icon name="arrow-right" [size]="18" /></a>
          }

          @if (!success && !requestSent) {
            <a routerLink="/auth" class="back-to-login"><bo-icon name="arrow-left" [size]="16" /> Voltar para entrar</a>
          }
        </div>
      </section>
    </main>
  `,
  styleUrls: ['./auth.tokens.css', './auth.showcase.css', './auth.page.css', './password-recovery.page.css']
})
export class PasswordRecoveryPage {
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  readonly token = this.route.snapshot.queryParamMap.get('token') ?? '';
  readonly requestMode = this.route.snapshot.routeConfig?.path === 'recuperar-senha';

  email = '';
  newPassword = '';
  confirmPassword = '';
  showPassword = false;
  showConfirmPassword = false;
  loading = false;
  success = false;
  requestSent = false;
  message = '';
  error = '';

  get hasMinLength(): boolean {
    return this.newPassword.length >= 8;
  }

  get hasValidByteLength(): boolean {
    return new TextEncoder().encode(this.newPassword).length <= 72;
  }

  get hasValidPassword(): boolean {
    return this.hasMinLength && this.hasValidByteLength;
  }

  get passwordsMatch(): boolean {
    return this.newPassword === this.confirmPassword;
  }

  clearFeedback(): void {
    this.error = '';
    this.message = '';
  }

  request(): void {
    if (this.loading) return;
    this.loading = true;
    this.error = '';
    this.message = '';
    this.auth.requestPasswordReset(this.email.trim()).subscribe({
      next: response => {
        this.message = response.message;
        this.requestSent = true;
        this.loading = false;
      },
      error: () => {
        this.error = 'Não foi possível processar a solicitação. Tente novamente mais tarde.';
        this.loading = false;
      }
    });
  }

  confirm(): void {
    if (this.loading || !this.token || !this.hasValidPassword || !this.passwordsMatch) return;
    this.loading = true;
    this.error = '';
    this.auth.confirmPasswordReset(this.token, this.newPassword).subscribe({
      next: () => {
        this.success = true;
        this.loading = false;
        this.newPassword = '';
        this.confirmPassword = '';
      },
      error: () => {
        this.error = 'Este link é inválido ou expirou. Solicite uma nova recuperação de senha.';
        this.loading = false;
      }
    });
  }
}
