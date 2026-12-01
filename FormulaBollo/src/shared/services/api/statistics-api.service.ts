import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { StatisticsHeadToHead, StatisticsOverview, StatisticsRecords } from '../../models/statistics';
import { BaseApiService } from '../baseApiService.service';
import { CacheService } from '../cache.service';

@Injectable({ providedIn: 'root' })
export class StatisticsApiService {
  private readonly httpClient = inject(HttpClient);
  private readonly baseApiService = inject(BaseApiService);
  private readonly cacheService = inject(CacheService);

  getRecords(): Observable<StatisticsRecords> {
    return this.cacheService.getOrLoad('statisticsRecords-v4', () =>
      this.httpClient.get<StatisticsRecords>(environment.apiUrl + '/statistics/records'));
  }

  getOverview(season: number): Observable<StatisticsOverview> {
    const params = this.baseApiService.createParams({ season });
    // Increment v2 if the overview response shape changes again.
    return this.cacheService.getOrLoad('statisticsOverview-v2-' + season, () =>
      this.httpClient.get<StatisticsOverview>(environment.apiUrl + '/statistics/overview', { params }));
  }

  getHeadToHead(season: number, a: string, b: string): Observable<StatisticsHeadToHead> {
    const params = this.baseApiService.createParams({ season, a, b });
    return this.cacheService.getOrLoad('statisticsHeadToHead-v1-' + JSON.stringify([season, a, b]), () =>
      this.httpClient.get<StatisticsHeadToHead>(environment.apiUrl + '/statistics/headToHead', { params }));
  }
}
