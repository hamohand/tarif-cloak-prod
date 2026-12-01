# Plan de Facturation & Paiements — Intradia (TCI SaaS `saas-dz-ue`)

## Vue d'ensemble

Ce document décrit le modèle de facturation, le routage multi-devises (**Chargily Pay DZD** pour l'Algérie / **Stripe EUR** pour l'Europe et l'International), le maintien du virement bancaire en parallèle, et les rappels d'expiration automatiques.

---

## Modèle de tarification et cycles

### Plans disponibles (`V39`)

| Type | Marchés | Description |
|---|---|---|
| `Essai gratuit` / `Invité` | `DZ` (DZD), `DEFAULT` (EUR) | Période d'essai unique (30 jours, quota limité, sans facturation) |
| Forfaits payants (`Essentiel`, `Pro / Transit`, `Entreprise`) | `DZ` (DZD), `DEFAULT` (EUR) | Forfaits ponctuels **1 mois (`MONTHLY`)** ou **1 an (`ANNUAL`, 2 mois offerts)** |

**Règles de cycle et d'accès :**
- **Cycle exact de jour `J` à jour `J-1` inclus** :
  - **1 mois (`MONTHLY`)** : du jour `J` au jour `J-1` du mois suivant inclus (`subscription_start_date` -> `subscription_end_date`).
  - **1 an (`ANNUAL`)** : du jour `J` au jour `J-1` de l'année suivante inclus, découpé en **12 sous-cycles mensuels** dont le quota est réinitialisé automatiquement chaque mois par `MonthlyPlanSchedulerService`.
- **Aucune reconduction automatique** : à l'échéance (`today > subscriptionEndDate`), les recherches assistées par IA sont suspendues jusqu'au renouvellement manuel (le décodage et la comparaison DZ <-> UE restent gratuits et illimités).
- **Prolongation anticipée** : le renouvellement du **même plan** avant échéance (lorsque le quota mensuel n'est pas épuisé) prolonge l'abonnement à la suite de la date de fin existante (`extendFromCurrentEndDate = true`). En cas de quota épuisé ou de changement de plan, le nouveau cycle démarre immédiatement.

**Contrôle d'accès (`PlanChangeService.canOrganizationMakeRequests`) :**
1. Organisation active (`enabled = true`)
2. Essai gratuit non expiré (pour les plans d'essai)
3. Période active : `today <= effectiveSubscriptionEnd`
4. Quota mensuel non atteint : `currentUsage < monthlyQuota`

---

## Paiements automatiques (Chargily DZD & Stripe EUR) + Virement parallèle

### Routage dynamique (`PaymentController`)

| Marché / Devise du plan | Passerelle | Moyens supportés | Mode |
|---|---|---|---|
| `DZ` / `DZD` | **Chargily Pay v2** | CIB (SATIM), Edahabia (Algérie Poste) | Paiement ponctuel 1 mois ou 1 an |
| `DEFAULT` / `EUR` | **Stripe Checkout** | Carte bancaire (`Mode.PAYMENT`) | Paiement ponctuel 1 mois ou 1 an |

- **Virement bancaire en parallèle** : même lorsque Chargily ou Stripe sont configurés, l'utilisateur conserve une option secondaire visible sur `/choose-plan`, `/organization/stats` et `/organization/invoices/:id` pour demander une activation par virement bancaire (`/organization/quote-requests`).
- **Repli automatique** : si les clés de la passerelle du marché cible sont absentes dans `.env`, `POST /api/payments/checkout` renvoie `manualInvoiceFallback = true` et redirige vers la demande par virement pré-remplie.

### Flux de paiement en ligne

```text
Utilisateur sur /choose-plan, /organization/stats ou /organization/invoices/:id
  -> POST /api/payments/checkout { pricingPlanId, billingPeriod: MONTHLY | ANNUAL }
     (ou POST /api/payments/invoices/{invoiceId}/checkout)
  <- { sessionId, url }  (URLs de redirection validées par PaymentRedirectUrlResolver)
Redirection vers Chargily / Stripe
  -> L'utilisateur valide son paiement
Webhook asynchrone (POST /api/webhooks/chargily ou POST /api/webhooks/stripe)
  -> Vérification signature (HMAC-SHA256 Chargily / Stripe-Signature)
  -> OnlinePaymentFulfillmentService (transactionnel + idempotent via processed_webhook_event, V47)
     1. Enregistrement Payment (SUCCEEDED)
     2. Activation forfait (PlanChangeService.activatePlan) + email de confirmation
     3. Génération d'une facture locale PAID (InvoiceService.generatePaidSubscriptionInvoice)
        ou passage de la facture existante à PAID
Retour utilisateur sur /payment/success (ou /payment/cancel en cas d'abandon)
  -> Polling léger sur GET /api/payments/confirmation-status + rafraîchissement des crédits
```

### Idempotence et sécurité (`V47`)

- **Table `processed_webhook_event`** (`UNIQUE (provider, event_id)`) + déduplication sur `payment_provider_payment_id` / `payment_provider_payment_intent_id` : empêche toute double activation ou double facture en cas de réessai webhook.
- **Anti-redirection ouverte** : `PaymentRedirectUrlResolver` n'accepte que les chemins relatifs (`/…`) ou les URLs partageant la même origine que `app.base-url` (`FRONTEND_URL`).
- **Chargily** : signature HMAC-SHA256 sur l'en-tête `signature` (utilise `CHARGILY_WEBHOOK_SECRET` si défini, sinon `CHARGILY_SECRET_KEY`).
- **Stripe** : vérification `Webhook.constructEvent` avec `STRIPE_WEBHOOK_SECRET`, traitement sur `checkout.session.completed` (`payment_status = paid`), en ignorant `payment_intent.succeeded` lorsqu'il porte `checkout_origin = tci_checkout`.

---

## Rappels d'expiration et facturation

- **Rappels J−7 et J−2** (`MonthlyPlanSchedulerService.sendSubscriptionExpirationReminders`, cron `0 0 8 * * ?`) :
  - Cible les organisations actives ayant un forfait payant arrivant à échéance dans **7 jours** ou **2 jours**.
  - Envoie un email `multipart/alternative` HTML + texte (`EmailService.sendSubscriptionExpirationReminderEmail`) avec lien direct vers `/choose-plan`.
  - Suivi idempotent dans les colonnes `organization.expiration_reminder_7d_sent_for` et `expiration_reminder_2d_sent_for` (`V47`).
- **Factures (`V48`)** :
  - Chaque paiement en ligne de forfait génère automatiquement une facture locale `PAID` (`INV-YYYYMM-ORG-ONLINE`, téléchargeable en PDF depuis `/organization/invoices`) avec sa devise réelle (`DZD` → `DA`, `EUR` → `€`) et des colonnes monétaires dimensionnées pour les forfaits DZD (`NUMERIC(16,6)` / `NUMERIC(14,2)`).
  - Les factures `PENDING` ou `OVERDUE` peuvent être réglées en ligne depuis `/organization/invoices/:id`.

---

## Configuration `.env` et tests sandbox

```env
# Chargily Pay (DZD)
CHARGILY_SECRET_KEY=test_sk_...
# CHARGILY_WEBHOOK_SECRET=        # Optionnel (sinon CHARGILY_SECRET_KEY est utilisé)
CHARGILY_API_URL=https://pay.chargily.net/test/api/v2

# Stripe (EUR)
STRIPE_SECRET_KEY=sk_test_...
STRIPE_PUBLISHABLE_KEY=pk_test_...
STRIPE_WEBHOOK_SECRET=whsec_...
```

- **Webhooks à déclarer en production** :
  - Chargily : `https://<FRONTEND_DOMAIN>/api/webhooks/chargily`
  - Stripe : `https://<FRONTEND_DOMAIN>/api/webhooks/stripe` (événements : `checkout.session.completed`, `checkout.session.expired`, `payment_intent.payment_failed`)
- **Test local Stripe CLI** :
  ```bash
  stripe listen --forward-to localhost:8081/webhooks/stripe
  ```

---

## Endpoints paiement

| Méthode | Endpoint | Accès | Description |
|---|---|---|---|
| GET | `/api/payments/providers-status` | Public | Indique si Chargily / Stripe sont configurés |
| GET | `/api/payments/wire-transfer-info` | Public | Coordonnées bancaires virement (si configurées) |
| POST | `/api/payments/checkout` | `ORGANIZATION` | Crée une session checkout (1 mois ou 1 an) ou repli virement |
| POST | `/api/payments/invoices/{invoiceId}/checkout` | `ORGANIZATION` | Crée une session checkout pour régler une facture |
| GET | `/api/payments/confirmation-status` | `ORGANIZATION` | Statut consolidé paiement + activation pour `/payment/success` |
| GET | `/api/payments/checkout-session/{sessionId}` | `ORGANIZATION` | Statut session Stripe (vérifie l'appartenance à l'organisation) |
| GET | `/api/payments/my-payments` | `ORGANIZATION` | Historique des paiements de l'organisation |
| POST | `/api/webhooks/chargily` | Public (HMAC) | Réception des webhooks Chargily Pay |
| POST | `/api/webhooks/stripe` | Public (Stripe-Signature) | Réception des webhooks Stripe |
