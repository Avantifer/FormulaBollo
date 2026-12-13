import { HttpClient, HttpHeaders, HttpResponse } from "@angular/common/http";
import { withSession } from '../auth.interceptor';
import { inject, Injectable } from "@angular/core";
import { finalize, Observable } from "rxjs";
import { environment } from "../../../environments/environment";
import { BaseApiService } from "../baseApiService.service";
import { CacheService } from "../cache.service";
import { Sprint } from "../../models/sprint";

@Injectable({
  providedIn: "root",
})
export class SprintApiService {
  private readonly httpClient: HttpClient = inject(HttpClient);
  private readonly baseApiService: BaseApiService = inject(BaseApiService);
  private readonly cacheService: CacheService = inject(CacheService);

  private readonly endpoint: string = "/sprints";

  getAllSprintPerRace(raceId: number): Observable<Sprint[]> {
    const cacheKey: string = `allSprintPerRace-${raceId}-0`;

    const params = this.baseApiService.createParams({ raceId: raceId });
    return this.cacheService.getOrLoad(cacheKey, () => this.httpClient.get<Sprint[]>(`${environment.apiUrl}${this.endpoint}/race`, { params }));
  }

  getAdminSprints(raceId: number): Observable<HttpResponse<Sprint[]>> {
    const params = this.baseApiService.createParams({ raceId });
    return this.httpClient.get<Sprint[]>(`${environment.apiUrl}${this.endpoint}/race`, { params, observe: 'response' });
  }

  saveSprints(sprints: Sprint[], version: string): Observable<HttpResponse<string>> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
      'X-Results-Version': version,
    });
    
    return this.httpClient.put(`${environment.apiUrl}${this.endpoint}/save`, sprints, { headers, context: withSession(), responseType: 'text', observe: 'response' }).pipe(
      finalize(() => this.cacheService.clearCache()),
    );
  }

  deleteSprintsFromRace(raceId: number): Observable<string> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      "Accept": "text/plain",
    });

    const params = this.baseApiService.createParams({ raceId });

    return this.httpClient.delete<string>(`${environment.apiUrl}${this.endpoint}/delete`, { headers, params, context: withSession(), responseType: "text" as "json"}
    ).pipe(finalize(() => this.cacheService.clearCache()));
  }
}
