import { Component, inject } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { AuthService } from '../../../core/services/auth.service';

@Component({
  selector: 'app-change-password',
  standalone: true,
  imports: [CommonModule, FormsModule],
  template: `
    <div class="change-pwd-container">
      <div class="change-pwd-card">
        <div class="card-header">
          <div class="icon-box">🔑</div>
          <h1>Changement de mot de passe</h1>
          @if (isForced) {
            <p class="forced-banner">
              Par sécurité, vous devez définir un nouveau mot de passe personnel lors de votre première connexion.
            </p>
          } @else {
            <p class="subtitle">Mettez à jour votre mot de passe de connexion locale.</p>
          }
        </div>

        @if (errorMessage) {
          <div class="error-box">{{ errorMessage }}</div>
        }

        @if (successMessage) {
          <div class="success-box">{{ successMessage }}</div>
        }

        <form (ngSubmit)="submit()" class="pwd-form">
          <div class="field-group">
            <label for="currentPassword">Mot de passe actuel</label>
            <input
              id="currentPassword"
              name="currentPassword"
              type="password"
              [(ngModel)]="currentPassword"
              autocomplete="current-password"
              required
              [disabled]="isSubmitting" />
          </div>

          <div class="field-group">
            <label for="newPassword">Nouveau mot de passe (8 caractères minimum)</label>
            <input
              id="newPassword"
              name="newPassword"
              type="password"
              [(ngModel)]="newPassword"
              autocomplete="new-password"
              required
              minlength="8"
              [disabled]="isSubmitting" />
          </div>

          <div class="field-group">
            <label for="confirmPassword">Confirmer le nouveau mot de passe</label>
            <input
              id="confirmPassword"
              name="confirmPassword"
              type="password"
              [(ngModel)]="confirmPassword"
              autocomplete="new-password"
              required
              [disabled]="isSubmitting" />
          </div>

          <div class="actions">
            <button type="submit" class="btn-primary" [disabled]="isSubmitting">
              {{ isSubmitting ? 'Enregistrement...' : 'Valider le nouveau mot de passe' }}
            </button>
            @if (!isForced) {
              <button type="button" class="btn-secondary" (click)="cancel()" [disabled]="isSubmitting">
                Retour
              </button>
            }
          </div>
        </form>
      </div>
    </div>
  `,
  styles: [`
    .change-pwd-container {
      display: flex;
      justify-content: center;
      align-items: center;
      min-height: 100vh;
      padding: 2rem;
      background: var(--neu-bg, #E0E5EC);
    }

    .change-pwd-card {
      background: var(--neu-card-violet, linear-gradient(145deg, #EAE8F8, #DDDAF0));
      padding: 2.5rem 2rem;
      border-radius: 28px;
      box-shadow: var(--neu-extruded, 9px 9px 16px rgba(163,177,198,0.6), -9px -9px 16px rgba(255,255,255,0.5));
      max-width: 460px;
      width: 100%;
    }

    .card-header {
      text-align: center;
      margin-bottom: 1.5rem;
    }

    .icon-box {
      font-size: 2.4rem;
      margin-bottom: 0.5rem;
    }

    h1 {
      margin: 0 0 0.5rem;
      font-size: 1.5rem;
      color: var(--ink, #1E293B);
    }

    .subtitle {
      margin: 0;
      color: var(--ink-muted, #475569);
      font-size: 0.95rem;
    }

    .forced-banner {
      margin: 0.75rem 0 0;
      padding: 0.75rem 1rem;
      border-radius: 12px;
      background: rgba(245, 158, 11, 0.14);
      border: 1px solid rgba(217, 119, 6, 0.35);
      color: #92400E;
      font-size: 0.9rem;
      text-align: left;
    }

    .error-box {
      margin-bottom: 1rem;
      padding: 0.75rem 1rem;
      border-radius: 12px;
      background: rgba(239, 68, 68, 0.12);
      border: 1px solid rgba(220, 38, 38, 0.35);
      color: #991B1B;
      font-size: 0.9rem;
    }

    .success-box {
      margin-bottom: 1rem;
      padding: 0.75rem 1rem;
      border-radius: 12px;
      background: rgba(16, 185, 129, 0.14);
      border: 1px solid rgba(5, 150, 105, 0.35);
      color: #065F46;
      font-size: 0.9rem;
    }

    .pwd-form {
      display: flex;
      flex-direction: column;
      gap: 1rem;
    }

    .field-group {
      display: flex;
      flex-direction: column;
      gap: 0.35rem;
      text-align: left;
    }

    label {
      font-size: 0.88rem;
      font-weight: 600;
      color: var(--ink, #1E293B);
    }

    input {
      padding: 0.75rem 0.9rem;
      border-radius: 12px;
      border: 1px solid rgba(100, 116, 139, 0.3);
      background: rgba(255, 255, 255, 0.85);
      font-size: 0.95rem;
      outline: none;
    }

    input:focus {
      border-color: #4F46E5;
      box-shadow: 0 0 0 3px rgba(79, 70, 229, 0.15);
    }

    .actions {
      display: flex;
      flex-direction: column;
      gap: 0.65rem;
      margin-top: 0.5rem;
    }

    .btn-primary {
      padding: 0.85rem 1.25rem;
      border: none;
      border-radius: 14px;
      background: linear-gradient(135deg, #4F46E5, #6366F1);
      color: #fff;
      font-weight: 600;
      font-size: 0.98rem;
      cursor: pointer;
    }

    .btn-primary:disabled {
      opacity: 0.6;
      cursor: not-allowed;
    }

    .btn-secondary {
      padding: 0.7rem 1rem;
      border: 1px solid rgba(100, 116, 139, 0.35);
      border-radius: 14px;
      background: transparent;
      color: var(--ink, #1E293B);
      font-weight: 500;
      cursor: pointer;
    }
  `]
})
export class ChangePasswordComponent {
  private authService = inject(AuthService);
  private router = inject(Router);

  currentPassword = '';
  newPassword = '';
  confirmPassword = '';
  isSubmitting = false;
  errorMessage = '';
  successMessage = '';

  get isForced(): boolean {
    return this.authService.mustChangePassword();
  }

  submit(): void {
    this.errorMessage = '';
    this.successMessage = '';

    if (!this.currentPassword) {
      this.errorMessage = 'Veuillez saisir votre mot de passe actuel.';
      return;
    }
    if (!this.newPassword || this.newPassword.length < 8) {
      this.errorMessage = 'Le nouveau mot de passe doit contenir au moins 8 caractères.';
      return;
    }
    if (this.newPassword !== this.confirmPassword) {
      this.errorMessage = 'Les nouveaux mots de passe ne correspondent pas.';
      return;
    }
    if (this.newPassword === this.currentPassword) {
      this.errorMessage = 'Le nouveau mot de passe doit être différent de l\'ancien.';
      return;
    }

    this.isSubmitting = true;
    this.authService.changeLocalPassword(this.currentPassword, this.newPassword).subscribe({
      next: () => {
        this.isSubmitting = false;
        this.successMessage = 'Mot de passe mis à jour avec succès.';
        this.router.navigate(['/']);
      },
      error: (err) => {
        this.isSubmitting = false;
        this.errorMessage = err?.error?.message || 'Impossible de modifier le mot de passe.';
      }
    });
  }

  cancel(): void {
    this.router.navigate(['/']);
  }
}
