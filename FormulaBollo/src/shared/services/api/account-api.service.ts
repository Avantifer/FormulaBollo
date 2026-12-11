import { HttpClient, HttpHeaders, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable, tap } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Account } from '../../models/account';

export interface AccountProfile {
  username: string;
  emailConfirmed: boolean;
}

@Injectable({
  providedIn: 'root'
})
export class AccountApiService {
  private readonly endpoint: string = "/account";
  private readonly httpClient: HttpClient = inject(HttpClient);
  private readonly deviceKey = 'device';
  private readonly deviceHeader = 'X-Device-Token';

  private withDevice(headers: HttpHeaders): HttpHeaders {
    const device = localStorage.getItem(this.deviceKey);
    return device ? headers.set(this.deviceHeader, device) : headers;
  }

  private rememberDevice(response: HttpResponse<string>): string {
    const device = response.headers.get(this.deviceHeader);
    if (device) localStorage.setItem(this.deviceKey, device);
    return response.body ?? '';
  }

  login(account: Account): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
    });

    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/login`, account,
      { headers: this.withDevice(headers), responseType: 'text', observe: 'response' })
      .pipe(map(response => this.rememberDevice(response)));
  }

  register(account: Account): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
    });

    return this.httpClient.post<string>(`${environment.apiUrl}${this.endpoint}/register`, account, { headers, responseType: "text" as "json" });
  }

  changePassword(password: string, token: string): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
      Authorization: `Bearer ${token}`,
    });

    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/changePassword`, { password },
      { headers: this.withDevice(headers), responseType: 'text', observe: 'response' })
      .pipe(map(response => this.rememberDevice(response)));
  }

  recoverPassword(email: string): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
    });

    return this.httpClient.post<string>(`${environment.apiUrl}${this.endpoint}/recoverPassword`, { email }, { headers, responseType: "text" as "json" });
  }

  confirmEmail(token: string): Observable<string> {
    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/confirmEmail`, { token }, { responseType: 'text' });
  }

  exchangeRecoveryToken(token: string): Observable<string> {
    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/exchangeRecovery`, { token }, { responseType: 'text' });
  }

  resendConfirmation(token: string): Observable<string> {
    const headers = new HttpHeaders({ Authorization: `Bearer ${token}` });
    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/resendConfirmation`, null, { headers, responseType: 'text' });
  }

  me(token: string): Observable<AccountProfile> {
    const headers = new HttpHeaders({ Authorization: `Bearer ${token}` });
    return this.httpClient.get<AccountProfile>(`${environment.apiUrl}${this.endpoint}/me`, { headers });
  }

  logout(token: string): Observable<string> {
    const headers = new HttpHeaders({ Authorization: `Bearer ${token}` });
    return this.httpClient.post(`${environment.apiUrl}${this.endpoint}/logout`, null, { headers, responseType: 'text' });
  }

  deleteAccount(currentPassword: string, token: string): Observable<string> {
    const headers = new HttpHeaders({ Authorization: `Bearer ${token}` });
    return this.httpClient.delete(`${environment.apiUrl}${this.endpoint}/me`,
      { headers: this.withDevice(headers), body: { currentPassword }, responseType: 'text' })
      .pipe(tap(() => localStorage.removeItem(this.deviceKey)));
  }

}
