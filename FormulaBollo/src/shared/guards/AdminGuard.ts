import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthJWTService } from '../services/authJWT.service';
import { MessageInfoService } from '../services/toastInfo.service';
import { WARNING_NO_ADMIN } from '../../app/constants';

export const adminGuard: CanActivateFn = (_route, state) => {
  const authJWTService = inject(AuthJWTService);
  const messageInfoService = inject(MessageInfoService);
  const router = inject(Router);
  const token = localStorage.getItem('auth');

  if (!authJWTService.isLogged() || !token) {
    void router.navigate(['/fantasy/login'], { queryParams: state.url === '/' ? {} : { returnUrl: state.url } });
    return false;
  }

  if (authJWTService.checkAdmin(token)) {
    return true;
  }

  void router.navigate(['/']);
  messageInfoService.showError(WARNING_NO_ADMIN, null);
  return false;
};
