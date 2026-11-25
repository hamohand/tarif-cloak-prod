import { Routes } from '@angular/router';
import { LoginComponent } from './login/login.component';
import { RegisterComponent } from './register/register.component';
import { ConfirmRegistrationComponent } from './confirm-registration/confirm-registration.component';
import { ChangePasswordComponent } from './change-password/change-password.component';
import { authGuard } from '../../core/guards/auth.guard';
import { saasOnlyGuard } from '../../core/guards/saas-only.guard';

export const AUTH_ROUTES: Routes = [
  { path: 'login', component: LoginComponent },
  { path: 'register', component: RegisterComponent, canActivate: [saasOnlyGuard] },
  { path: 'confirm-registration', component: ConfirmRegistrationComponent },
  { path: 'change-password', component: ChangePasswordComponent, canActivate: [authGuard] }
];
