import { inject, Injectable } from "@angular/core";
import { decodeJwtPayload } from '../utils/jwt';
import { MessageInfoService } from "./toastInfo.service";
import { AccountApiService } from './api/account-api.service';

export function readSessionToken(): string | null {
  try { return localStorage.getItem('auth'); } catch { return null; }
}

@Injectable({
  providedIn: "root"
})
export class AuthJWTService {

  private readonly messageInfoService: MessageInfoService = inject(MessageInfoService);
  private readonly accountApiService = inject(AccountApiService);
  
  isUserLogged: boolean = false;

  /**
   * Checks if the user associated with the given JWT token is an admin.
   * @param jwt - The JWT token to check.
   * @returns A boolean indicating whether the user is an admin or not.
   */
  checkAdmin(jwt: string): boolean {
    if (!this.checkTokenValid(jwt)) return false;
    let isAdmin: boolean = false;
    const token = decodeJwtPayload(jwt);

    if (token?.['admin']) isAdmin = true;

    return isAdmin;
  }

  /**
   * Checks if a JWT token is valid.
   * @param token - The JWT token to be checked.
   * @returns A boolean indicating whether the token is valid or not.
   */
  checkTokenValid(token: string | null | undefined): boolean {
    try {
      if (!token || token.split('.').length !== 3) return false;
      const parts = token.split('.');
      if (!parts.every(part => /^[A-Za-z0-9_-]+={0,2}$/.test(part))) return false;
      const header = JSON.parse(atob(parts[0].replace(/-/g, '+').replace(/_/g, '/')));
      if (typeof header?.alg !== 'string' || header.alg.toLowerCase() === 'none') return false;
      const tokenDecoded = decodeJwtPayload(token);
      return !!tokenDecoded?.['userId'] && typeof tokenDecoded['exp'] === 'number'
        && Number.isFinite(tokenDecoded['exp']) && tokenDecoded['exp'] > Date.now() / 1000;
    } catch {
      return false;
    }
  }

  /**
   * Returns the id from a JWT token.
   * @param token - The JWT token.
   * @returns The id extracted from the token.
   */
  getIdFromToken(token: string): string {
    if (!this.checkTokenValid(token)) return '';
    let id: string = "";
    const tokenDecoded = decodeJwtPayload(token);

    if (tokenDecoded?.['userId']) id = tokenDecoded['userId'];

    return id;
  }

  /**
   * Returns the username from a JWT token.
   * @param token - The JWT token.
   * @returns The username extracted from the token.
   */
  getUsernameFromToken(token: string): string {
    if (!this.checkTokenValid(token)) return '';
    let username: string = "";
    const tokenDecoded = decodeJwtPayload(token);

    if (tokenDecoded?.['sub']) username = tokenDecoded['sub'];

    return username;
  }

  /**
   * Checks if the user is currently logged in by verifying the presence of a JWT token in local storage.
   * @returns Returns true if the user is logged in, false otherwise.
   */
  isLogged(): boolean {
    let isLogged: boolean = false;
    const token = readSessionToken();

    isLogged = this.checkTokenValid(token);
    if (!isLogged) this.clearSession();
    this.isUserLogged = isLogged;
    return isLogged;
  }

  /**
   * Cierra la sesión local y revoca las sesiones de la cuenta en el servidor.
   */
  logOut(): void {
    const token = localStorage.getItem('auth');
    this.clearSession();
    // Sin sesión local ni withSession(), un 401 no provoca la redirección del interceptor.
    if (token) {
      this.accountApiService.logout(token).subscribe({
        next: () => this.messageInfoService.showInfo('Has cerrado sesión correctamente'),
        error: () => this.messageInfoService.showWarn('Solo se ha cerrado la sesión en este navegador. En otros dispositivos puede seguir abierta.')
      });
    } else {
      this.messageInfoService.showInfo('Has cerrado sesión correctamente');
    }
  }

  clearSession(): void {
    try { localStorage.removeItem('auth'); } catch { /* Storage may be disabled. */ }
    this.isUserLogged = false;
  }
}
