import { Component, inject } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { AuthService } from './auth.service';

@Component({
  selector: 'app-password-recovery-page',
  standalone: true,
  imports: [FormsModule, RouterLink],
  template: `
    <main class="recovery">
      <section class="recovery-card">
        <a routerLink="/" class="brand">Boraê</a>
        @if (token) {
          <h1>Crie uma nova senha</h1>
          <p>Escolha uma senha segura para voltar à sua conta.</p>
          <form (ngSubmit)="confirm()" #form="ngForm">
            <label for="newPassword">Nova senha</label>
            <input id="newPassword" name="newPassword" type="password" [(ngModel)]="newPassword"
              minlength="8" maxlength="72" autocomplete="new-password" required>
            <button type="submit" [disabled]="loading || !form.valid">Redefinir senha</button>
          </form>
        } @else {
          <h1>Recuperar senha</h1>
          <p>Informe o e-mail da sua conta. Se houver uma conta associada, enviaremos um link de recuperação.</p>
          <form (ngSubmit)="request()" #form="ngForm">
            <label for="email">E-mail</label>
            <input id="email" name="email" type="email" [(ngModel)]="email" autocomplete="email" required email maxlength="255">
            <button type="submit" [disabled]="loading || !form.valid">Enviar instruções</button>
          </form>
        }
        @if (message) { <p class="message" role="status">{{ message }}</p> }
        @if (error) { <p class="error" role="alert">{{ error }}</p> }
        <a routerLink="/auth" class="back">Voltar para entrar</a>
      </section>
    </main>
  `,
  styles: [`
    :host{display:block;min-height:100vh;background:var(--surface,#f7f5f1);color:var(--ink,#202020)}
    .recovery{min-height:100vh;display:grid;place-items:center;padding:24px}
    .recovery-card{width:min(100%,440px);padding:36px;border:1px solid #ddd;border-radius:20px;background:#fff;box-shadow:0 16px 48px #00000012}
    .brand{display:inline-block;margin-bottom:28px;color:#f26b21;font-weight:800;font-size:22px;text-decoration:none}
    h1{margin:0 0 8px;font-size:28px}p{line-height:1.6;color:#666}
    form{display:grid;gap:12px;margin-top:24px}label{font-weight:600}
    input{height:48px;padding:0 14px;border:1px solid #ccc;border-radius:10px;font:inherit}
    button{height:48px;border:0;border-radius:10px;background:#f26b21;color:white;font-weight:700;cursor:pointer}
    button:disabled{opacity:.55;cursor:not-allowed}.message{color:#187044}.error{color:#b42318}
    .back{display:inline-block;margin-top:24px;color:#b84d13}
  `]
})
export class PasswordRecoveryPage {
  private readonly auth = inject(AuthService);
  private readonly route = inject(ActivatedRoute);
  readonly token = this.route.snapshot.queryParamMap.get('token') ?? '';
  email = '';
  newPassword = '';
  loading = false;
  message = '';
  error = '';

  request(): void {
    if (this.loading) return;
    this.loading = true; this.error = ''; this.message = '';
    this.auth.requestPasswordReset(this.email.trim()).subscribe({
      next: response => { this.message = response.message; this.loading = false; },
      error: () => { this.error = 'Não foi possível processar a solicitação. Tente novamente mais tarde.'; this.loading = false; }
    });
  }

  confirm(): void {
    if (this.loading || !this.token) return;
    this.loading = true; this.error = ''; this.message = '';
    this.auth.confirmPasswordReset(this.token, this.newPassword).subscribe({
      next: () => { this.message = 'Senha redefinida com sucesso. Você já pode entrar com a nova senha.'; this.loading = false; this.newPassword = ''; },
      error: () => { this.error = 'Este link é inválido ou expirou. Solicite uma nova recuperação de senha.'; this.loading = false; }
    });
  }
}
