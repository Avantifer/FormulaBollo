import { HttpClient } from "@angular/common/http";
import { inject, Injectable } from "@angular/core";
import { Observable } from "rxjs";
import { environment } from '../../../environments/environment';

@Injectable({
  providedIn: "root",
})
export class CacheApiService {
  private readonly httpClient: HttpClient = inject(HttpClient);
  private readonly endpoint: string = "/cache";

  getCache(): Observable<number> {
    return this.httpClient.get<number>(`${environment.apiUrl}${this.endpoint}/current`);
  }

}
