import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthJWTService } from '../services/authJWT.service';
import { MessageInfoService } from '../services/toastInfo.service';

export const recoverPasswordGuard: CanActivateFn = (_route, _state) => {
  const authJWTService = inject(AuthJWTService);
  if (!authJWTService.isLogged()) {
    return true;
  }

  inject(MessageInfoService).showInfo('Ya tienes la sesión iniciada. Ciérrala para usar el enlace de recuperación.');
  void inject(Router).navigate(['/fantasy']);
  return false;
};
