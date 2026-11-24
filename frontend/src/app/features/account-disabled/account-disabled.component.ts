import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';

/**
 * Page affichée aux comptes portant le rôle DESACTIVE :
 * le compte existe toujours mais n'est rattaché à aucune organisation.
 */
@Component({
  selector: 'app-account-disabled',
  standalone: true,
  imports: [CommonModule, RouterLink],
  template: `
    <div class="disabled-page">
      <div class="disabled-container">
        <div class="disabled-icon">🔒</div>
        <h1 class="disabled-title">Compte désactivé</h1>
        <p class="disabled-message">
          Votre compte n'est rattaché à <strong>aucune organisation</strong>.
          Vous n'avez donc plus accès aux recherches.
        </p>
        <ul class="disabled-options">
          <li>Une organisation peut vous <strong>inviter</strong> avec votre adresse email :
            votre compte sera réactivé et vous garderez votre mot de passe.</li>
          <li>Vous pouvez aussi <strong>créer votre organisation</strong> en vous inscrivant
            avec cette même adresse email.</li>
        </ul>
        <div class="disabled-actions">
          <a routerLink="/auth/register" class="action-btn primary">Créer mon organisation</a>
          <button type="button" class="action-btn" (click)="logout()">Se déconnecter</button>
        </div>
      </div>
    </div>
  `,
  styles: [`
    .disabled-page {
      min-height: 100vh;
      background: var(--neu-bg, #E0E5EC);
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 2rem 1rem;
    }
    .disabled-container {
      max-width: 560px;
      width: 100%;
      background: var(--neu-card-bg, linear-gradient(145deg, #E8ECF2, #D8DDE4));
      border-radius: var(--neu-radius-container, 32px);
      padding: 3rem 2.5rem;
      box-shadow: var(--neu-extruded, 9px 9px 16px rgba(163,177,198,0.6), -9px -9px 16px rgba(255,255,255,0.5));
      text-align: center;
    }
    .disabled-icon { font-size: 3rem; margin-bottom: 1rem; }
    .disabled-title {
      font-family: var(--font-display, 'Plus Jakarta Sans', sans-serif);
      font-size: 1.6rem;
      font-weight: 700;
      color: var(--neu-text-heading, #2D3748);
      margin-bottom: 1rem;
    }
    .disabled-message {
      color: var(--neu-text-primary, #3D4852);
      line-height: 1.6;
      margin-bottom: 1.25rem;
    }
    .disabled-options {
      text-align: left;
      color: var(--neu-text-muted, #6B7280);
      line-height: 1.6;
      margin: 0 0 2rem 1.25rem;
      padding: 0;
    }
    .disabled-options li { margin-bottom: 0.5rem; }
    .disabled-actions {
      display: flex;
      flex-wrap: wrap;
      gap: 0.75rem;
      justify-content: center;
    }
    .action-btn {
      padding: 0.8rem 1.5rem;
      border-radius: 50px;
      border: none;
      font-weight: 600;
      cursor: pointer;
      text-decoration: none;
      background: var(--neu-bg, #E0E5EC);
      color: var(--neu-text-primary, #3D4852);
      box-shadow: var(--neu-extruded-sm, 5px 5px 10px rgba(163,177,198,0.5), -5px -5px 10px rgba(255,255,255,0.4));
      min-height: 44px;
    }
    .action-btn.primary { color: var(--neu-accent, #6C63FF); }
    .action-btn:focus-visible { outline: 2px solid var(--neu-accent, #6C63FF); outline-offset: 2px; }
    @media (max-width: 768px) {
      .disabled-container { padding: 2rem 1.5rem; border-radius: var(--neu-radius-inner, 12px); }
    }
  `]
})
export class AccountDisabledComponent {
  private authService = inject(AuthService);

  logout(): void {
    this.authService.logout();
  }
}
