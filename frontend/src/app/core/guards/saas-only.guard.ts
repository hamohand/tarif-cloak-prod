import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { EditionService } from '../services/edition.service';

/**
 * Restreint l'accès d'une route à l'édition SaaS (masquée en édition locale).
 */
export const saasOnlyGuard: CanActivateFn = () => {
  const editionService = inject(EditionService);
  if (editionService.isLocalMode()) {
    return inject(Router).createUrlTree(['/']);
  }
  return true;
};
