import { HttpContext, HttpContextToken, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, throwError } from 'rxjs';
import { AuthJWTService, readSessionToken } from './authJWT.service';
import { environment } from '../../environments/environment';

export const WITH_SESSION = new HttpContextToken<boolean>(() => false);

export function withSession(): HttpContext {
  return new HttpContext().set(WITH_SESSION, true);
}

export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const auth = inject(AuthJWTService);
  const router = inject(Router);
  const credentialsRequest = /\/account\/(login|register)(?:[/?]|$)/.test(request.url);
  const sessionToken = readSessionToken();
  const markedSessionRequest = request.context.get(WITH_SESSION)
    && new URL(request.url, location.origin).origin === new URL(environment.apiUrl).origin;
  if (markedSessionRequest && !request.headers.has('Authorization') && sessionToken) {
    request = request.clone({ setHeaders: { Authorization: `Bearer ${sessionToken}` } });
  }
  const authorization = request.headers.get('Authorization');
  // A parallel response may clear this session before this request fails.
  const sessionRequest = sessionToken !== null && authorization === `Bearer ${sessionToken}`;
  return next(request).pipe(catchError((error: unknown) => {
    const currentToken = readSessionToken();
    if (error instanceof HttpErrorResponse && error.status === 401
        && (authorization === `Bearer ${currentToken}`
          || (currentToken === null && (sessionRequest || (markedSessionRequest && authorization === null))))
        && !credentialsRequest) {
      auth.clearSession();
      const returnUrl = router.url;
      if (returnUrl.split(/[?#]/)[0] !== '/fantasy/login') {
        if (returnUrl === '/') void router.navigate(['/fantasy/login']);
        else void router.navigate(['/fantasy/login'], { queryParams: { returnUrl } });
      }
    }
    return throwError(() => error);
  }));
};
