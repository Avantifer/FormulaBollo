import { HttpClient, HttpHeaders } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Account } from '../../models/account';

@Injectable({
  providedIn: 'root'
})
export class AccountApiService {
  private readonly endpoint: string = "/account";
  private readonly httpClient: HttpClient = inject(HttpClient);

  login(account: Account): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
    });

    return this.httpClient.post<string>(`${environment.apiUrl}${this.endpoint}/login`, account, { headers, responseType: "text" as "json" });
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

    return this.httpClient.post<string>(`${environment.apiUrl}${this.endpoint}/changePassword`, { password }, { headers, responseType: "text" as "json" });
  }

  recoverPassword(email: string): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
    });

    return this.httpClient.post<string>(`${environment.apiUrl}${this.endpoint}/recoverPassword`, { email }, { headers, responseType: "text" as "json" });
  }

}
