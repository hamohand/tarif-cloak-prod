// ⚠️ FICHIER GÉNÉRÉ AUTOMATIQUEMENT - NE PAS MODIFIER MANUELLEMENT
// Généré le : 2026-11-25T17:26:14.602Z
// Configuré via : generate-env.js

import { Environment } from './environment.interface';

export const environment: Environment = {
  production: true,
  keycloak: {
    issuer: 'https://auth.hscode.enclume-numerique.com/realms/hscode-realm',
    realm: 'hscode-realm',
    clientId: 'frontend-client',
    redirectUri: window.location.origin + '/'
  },
  apiUrl: '/api',
  marketVersion: 'DZ', // DEFAULT, DZ, etc. - Configuré via MARKET_VERSION
  betaMode: false,
  appEdition: 'saas-dz-ue',
  authMode: 'keycloak',
  aiProvider: 'openai'
} as Environment;
