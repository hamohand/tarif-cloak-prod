import {
  ApplicationConfig,
  importProvidersFrom,
  inject,
  provideAppInitializer
} from '@angular/core';
import { provideRouter } from '@angular/router';

import { routes } from './app.routes';
import {provideHttpClient, withInterceptors} from '@angular/common/http';
import {OAuthModule} from 'angular-oauth2-oidc';
import {authInterceptor} from './core/config/auth.interceptor';
import { EditionService } from './core/services/edition.service';
import { environment } from '../environments/environment';

export const appConfig: ApplicationConfig = {
  providers: [
    provideAppInitializer(() => inject(EditionService).load()),
    provideRouter(routes),
    importProvidersFrom(
      OAuthModule.forRoot({
        resourceServer: {
          // Utiliser environment.apiUrl pour la prod, et ajouter localhost pour le dev
          allowedUrls: environment.production 
            ? [environment.apiUrl] 
            : ['http://localhost:8081/api', environment.apiUrl],
          sendAccessToken: true
        }
      })
    ),
    provideHttpClient(
      withInterceptors([authInterceptor])
    )
  ]
};
