import { Routes } from '@angular/router';
import { RouterModule } from '@angular/router';

import { HomeComponent } from './shared/home/home.component';
import { DashboardComponent } from './features/dashboard/dashboard.component';
import { authGuard } from './core/guards/auth.guard';
import { AUTH_ROUTES } from './features/auth/auth.routes';
import {RegisterComponent} from './features/auth/register/register.component';
import {LoginComponent} from './features/auth/login/login.component';
import {SearchComponent} from './tarif/search/search.component';
import {TarifComponent} from './tarif/home/tarif.component';
import {TARIF_ROUTES} from './tarif/tarif.routes';
import { StatsComponent } from './features/admin/stats/stats.component';
import { OrganizationsComponent } from './features/admin/organizations/organizations.component';
import { UserDashboardComponent } from './features/user/dashboard/dashboard.component';
import { AlertsComponent } from './features/user/alerts/alerts.component';
import { InvoicesComponent } from './features/user/invoices/invoices.component';
import { InvoiceDetailComponent } from './features/user/invoices/invoice-detail.component';
import { InvoicesAdminComponent } from './features/admin/invoices/invoices-admin.component';
import { InvoiceDetailAdminComponent } from './features/admin/invoices/invoice-detail-admin.component';
import { QuoteRequestsAdminComponent } from './features/admin/quote-requests/quote-requests-admin.component';
import { PendingRegistrationsComponent } from './features/admin/pending-registrations/pending-registrations.component';
import { PricingPlansComponent } from './features/pricing/pricing-plans.component';
import { OrganizationAccountComponent } from './features/organization/organization-account.component';
import { OrganizationStatsComponent } from './features/organization/organization-stats.component';
import { QuoteRequestsComponent } from './features/organization/quote-requests.component';
import { collaboratorGuard } from './core/guards/collaborator.guard';
import { organizationGuard } from './core/guards/organization.guard';
import { adminGuard } from './core/guards/admin.guard';
import { localRequireAuthGuard } from './core/guards/local-require-auth.guard';
import { saasOnlyGuard } from './core/guards/saas-only.guard';
import { AccountDisabledComponent } from './features/account-disabled/account-disabled.component';
import { ChoosePlanComponent } from './features/choose-plan/choose-plan.component';
import { AccessExpiredComponent } from './features/access-expired/access-expired.component';
import { HelpComponent } from './features/help/help.component';

export const routes: Routes = [
  { path: '', component: HomeComponent, canActivate: [localRequireAuthGuard] },
  { path: 'pricing', component: PricingPlansComponent, canActivate: [saasOnlyGuard] },
  {
    path: 'auth',
    children: AUTH_ROUTES
  },
  {
    path: 'choose-plan',
    component: ChoosePlanComponent,
    canActivate: [saasOnlyGuard, authGuard]
  },
  {
    path: 'access-expired',
    component: AccessExpiredComponent
  },
  {
    path: 'compte-desactive',
    component: AccountDisabledComponent,
    canActivate: [authGuard]
  },
  {
    path: 'aide',
    component: HelpComponent,
    canActivate: [localRequireAuthGuard]
  },
  {
    path: 'recherche',
    children: TARIF_ROUTES,
    component: TarifComponent,
    canActivate: [localRequireAuthGuard]
  },
  {
    path: 'dashboard',
    component: UserDashboardComponent,
    canActivate: [authGuard, collaboratorGuard]
  },
  {
    path: 'alerts',
    component: AlertsComponent,
    canActivate: [saasOnlyGuard, authGuard, collaboratorGuard]
  },
  {
    path: 'organization/account',
    component: OrganizationAccountComponent,
    canActivate: [authGuard, organizationGuard]
  },
  {
    path: 'organization/stats',
    component: OrganizationStatsComponent,
    canActivate: [authGuard, organizationGuard]
  },
  {
    path: 'organization/invoices',
    component: InvoicesComponent,
    canActivate: [saasOnlyGuard, authGuard, organizationGuard]
  },
  {
    path: 'organization/invoices/:id',
    component: InvoiceDetailComponent,
    canActivate: [saasOnlyGuard, authGuard, organizationGuard]
  },
  {
    path: 'organization/quote-requests',
    component: QuoteRequestsComponent,
    canActivate: [saasOnlyGuard, authGuard, organizationGuard]
  },
  {
    path: 'admin/stats',
    component: StatsComponent,
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/organizations',
    component: OrganizationsComponent,
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/invoices',
    component: InvoicesAdminComponent,
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/invoices/:id',
    component: InvoiceDetailAdminComponent,
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/quote-requests',
    component: QuoteRequestsAdminComponent,
    data: { mode: 'QUOTE' },
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/activation-requests',
    component: QuoteRequestsAdminComponent,
    data: { mode: 'ACTIVATION' },
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  {
    path: 'admin/pending-registrations',
    component: PendingRegistrationsComponent,
    canActivate: [saasOnlyGuard, authGuard, adminGuard]
  },
  { path: '**', redirectTo: '' }
];

export const AppRoutingModule = RouterModule.forRoot(routes, {
  onSameUrlNavigation: 'reload',
  scrollPositionRestoration: 'enabled'
});


