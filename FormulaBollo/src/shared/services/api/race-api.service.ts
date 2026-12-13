import { HttpClient, HttpHeaders, HttpResponse } from "@angular/common/http";
import { withSession } from '../auth.interceptor';
import { inject, Injectable } from "@angular/core";
import { BaseApiService } from "../baseApiService.service";
import { Race } from "../../models/race";
import { Result } from "../../models/result";
import { environment } from "../../../environments/environment";
import { finalize, Observable } from "rxjs";
import { CacheService } from "../cache.service";

@Injectable({
  providedIn: "root",
})
export class RaceApiService {
  private readonly httpClient: HttpClient = inject(HttpClient);
  private readonly baseApiService: BaseApiService = inject(BaseApiService);
  private readonly cacheService: CacheService = inject(CacheService);
  
  private readonly endpoint: string = "/races";

  getAllRaces(seasonNumber: number): Observable<Race[]> {
    const cacheKey: string = `allRaces-${seasonNumber}`;

    const params = this.baseApiService.createParams({ season: seasonNumber });
    return this.cacheService.getOrLoad(cacheKey, () => this.httpClient.get<Race[]>(`${environment.apiUrl}${this.endpoint}/all`, { params }));
  }

  getActualRace(seasonNumber: number): Observable<Race> {
    const cacheKey: string = `actualRace-${seasonNumber}`;

    const params = this.baseApiService.createParams({ season: seasonNumber });
    return this.cacheService.getOrLoad(cacheKey, () => this.httpClient.get<Race>(`${environment.apiUrl}${this.endpoint}/actual`, { params }));
  }

  getAllRacesFinishedAndActual(seasonNumber: number): Observable<Race[]> {
    const cacheKey: string = `allRacesFinishedAndActual-${seasonNumber}`;

    const params = this.baseApiService.createParams({ season: seasonNumber });
    return this.cacheService.getOrLoad(cacheKey, () => this.httpClient.get<Race[]>(`${environment.apiUrl}${this.endpoint}/allFinishedAndActual`, { params }));
  }

  closeRace(race: Race, results: Result[], version: string): Observable<HttpResponse<string>> {
    const headers = new HttpHeaders({
      "Content-Type": "application/json",
      Accept: "text/plain",
      'X-Results-Version': version,
    });
    return this.httpClient.put(`${environment.apiUrl}${this.endpoint}/close`, { race, results }, { headers, context: withSession(), responseType: 'text', observe: 'response' }).pipe(
      finalize(() => this.cacheService.clearCache()),
    );
  }
}
