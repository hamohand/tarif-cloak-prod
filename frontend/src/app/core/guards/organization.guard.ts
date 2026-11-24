import { CanActivateFn, Router } from '@angular/router';
import { inject } from '@angular/core';
import { AuthService } from '../services/auth.service';
import { map, take } from 'rxjs/operators';
import { of } from 'rxjs';

export const organizationGuard: CanActivateFn = () => {
  const authService = inject(AuthService);
  const router = inject(Router);

  // Compte sans organisation (rôle DESACTIVE) : page dédiée
  if (authService.hasRole('DESACTIVE') && !authService.hasRole('ADMIN')) {
    return of(router.createUrlTree(['/compte-desactive']));
  }

  return authService.isOrganizationAccount().pipe(
    take(1),
    map(isOrg => {
      if (isOrg) {
        return true;
      }
      router.navigate(['/dashboard']);
      return false;
    })
  );
};
