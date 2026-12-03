import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthJWTService } from '../services/authJWT.service';

export const recoverPasswordGuard: CanActivateFn = (_route, _state) => {
  const authJWTService = inject(AuthJWTService);
  if (!authJWTService.isLogged()) {
    return true;
  }

  void inject(Router).navigate(['/fantasy']);
  return false;
};
