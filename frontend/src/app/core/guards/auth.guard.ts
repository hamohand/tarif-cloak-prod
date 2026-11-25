import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { EditionService } from '../services/edition.service';
import { map, take } from 'rxjs/operators';
import { of } from 'rxjs';

export const authGuard: CanActivateFn = (route, state) => {
  const authService = inject(AuthService);
  const editionService = inject(EditionService);
  const router = inject(Router);

  const tokenValid = authService.isTokenValid();

  if (!tokenValid) {
    authService.login();
    return of(false);
  }

  if (
    editionService.isLocalAuth() &&
    authService.mustChangePassword() &&
    !state.url.startsWith('/auth/change-password')
  ) {
    return of(router.createUrlTree(['/auth/change-password']));
  }

  return authService.isAuthenticated().pipe(
    take(1),
    map(isAuthenticated => {
      if (isAuthenticated || authService.isTokenValid()) {
        return true;
      }
      authService.login();
      return false;
    })
  );
};
