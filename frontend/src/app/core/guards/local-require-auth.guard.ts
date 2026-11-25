import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { EditionService } from '../services/edition.service';

/**
 * En édition locale, exige une session authentifiée valide sur l'ensemble des routes.
 * Sans effet en mode SaaS.
 */
export const localRequireAuthGuard: CanActivateFn = (_route, state) => {
  const editionService = inject(EditionService);
  if (!editionService.isLocalMode()) {
    return true;
  }

  const authService = inject(AuthService);
  const router = inject(Router);
  if (!authService.isTokenValid()) {
    return router.createUrlTree(['/auth/login']);
  }

  if (
    editionService.isLocalAuth() &&
    authService.mustChangePassword() &&
    !state.url.startsWith('/auth/change-password')
  ) {
    return router.createUrlTree(['/auth/change-password']);
  }

  return true;
};
