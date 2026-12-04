import { provideHttpClient, withInterceptors, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideZonelessChangeDetection } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { MessageService } from 'primeng/api';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Account } from '../../models/account';
import { Race } from '../../models/race';
import { authInterceptor, WITH_SESSION } from '../auth.interceptor';
import { CacheService } from '../cache.service';
import { AccountApiService } from './account-api.service';
import { FantasyApiService } from './fantasy-api.service';
import { PenaltiesApiService } from './penalties-api.service';
import { RaceApiService } from './race-api.service';
import { ResultApiService } from './result-api.service';
import { SprintApiService } from './sprint-api.service';

describe('API session header contract', () => {
  let http: HttpTestingController;
  let token: string;
  const race = new Race(12, 'GP Test', '', '', new Date('2026-05-01'), environment.seasonActual, 0);
  const election = {
    race: { id: 12 }, driverOne: { id: 1 }, driverTwo: { id: 2 }, driverThree: { id: 3 },
    teamOne: { id: 4 }, teamTwo: { id: 5 }
  };

  function jwt(exp: number): string {
    return `${btoa('{"alg":"HS256"}')}.${btoa(JSON.stringify({ userId: 1, exp }))}.signature`;
  }

  beforeEach(() => {
    localStorage.clear();
    TestBed.configureTestingModule({ providers: [
      provideZonelessChangeDetection(),
      provideHttpClient(withXhr(), withInterceptors([authInterceptor])), provideHttpClientTesting(),
      provideRouter([]), MessageService
    ] });
    http = TestBed.inject(HttpTestingController);
    TestBed.inject(CacheService).clearCache();
    token = jwt(Date.now() / 1000 + 300);
    localStorage.setItem('auth', token);
  });

  afterEach(() => {
    http.verify();
    TestBed.inject(CacheService).clearCache();
    localStorage.clear();
  });

  const sessionCalls: { name: string; method: string; path: string; call: () => Observable<unknown> }[] = [
    { name: 'saveFantasyElection', method: 'POST', path: '/fantasy/saveFantasyElection',
      call: () => TestBed.inject(FantasyApiService).saveFantasyElection(election) },
    { name: 'getAdminPrices', method: 'GET', path: '/fantasy/adminPrices',
      call: () => TestBed.inject(FantasyApiService).getAdminPrices(12) },
    { name: 'saveAdminPrices', method: 'PUT', path: '/fantasy/adminPrices',
      call: () => TestBed.inject(FantasyApiService).saveAdminPrices(12, { drivers: [], teams: [] }) },
    { name: 'getFantasyElection', method: 'GET', path: '/fantasy/fantasyElection',
      call: () => TestBed.inject(FantasyApiService).getFantasyElection(12) },
    { name: 'savePenalties', method: 'PUT', path: '/penalties/save',
      call: () => TestBed.inject(PenaltiesApiService).savePenalties([], 1, 12, 1) },
    { name: 'closeRace', method: 'PUT', path: '/races/close',
      call: () => TestBed.inject(RaceApiService).closeRace(race, [], 'version') },
    { name: 'deleteResultsFromRace', method: 'DELETE', path: '/results/delete',
      call: () => TestBed.inject(ResultApiService).deleteResultsFromRace(12) },
    { name: 'saveSprints', method: 'PUT', path: '/sprints/save',
      call: () => TestBed.inject(SprintApiService).saveSprints([], 'version') },
    { name: 'deleteSprintsFromRace', method: 'DELETE', path: '/sprints/delete',
      call: () => TestBed.inject(SprintApiService).deleteSprintsFromRace(12) }
  ];

  for (const { name, method, path, call } of sessionCalls) {
    it(`${name} opts in and sends the session bearer`, () => {
      call().subscribe();
      const request = http.expectOne(r => r.url === `${environment.apiUrl}${path}`);
      expect(request.request.method).toBe(method);
      expect(request.request.headers.get('Authorization')).toBe(`Bearer ${token}`);
      expect(request.request.context.get(WITH_SESSION)).toBeTrue();
      request.flush(request.request.responseType === 'text' ? 'Saved' : {});
    });
  }

  const publicCalls: { name: string; method: string; path: string; call: () => Observable<unknown> }[] = [
    { name: 'race all', method: 'GET', path: '/races/all',
      call: () => TestBed.inject(RaceApiService).getAllRaces(1) },
    { name: 'electionStatus', method: 'GET', path: '/fantasy/electionStatus',
      call: () => TestBed.inject(FantasyApiService).getElectionStatus() },
    { name: 'sprints per race', method: 'GET', path: '/sprints/race',
      call: () => TestBed.inject(SprintApiService).getAllSprintPerRace(12) },
    { name: 'login', method: 'POST', path: '/account/login',
      call: () => TestBed.inject(AccountApiService).login(new Account('test-user', 'password')) },
    { name: 'register', method: 'POST', path: '/account/register',
      call: () => TestBed.inject(AccountApiService).register(new Account(1, 'test-user', 'password', 'test@example.com', 0)) },
    { name: 'recoverPassword', method: 'POST', path: '/account/recoverPassword',
      call: () => TestBed.inject(AccountApiService).recoverPassword('test@example.com') },
    { name: 'confirmEmail', method: 'POST', path: '/account/confirmEmail',
      call: () => TestBed.inject(AccountApiService).confirmEmail('confirmation-token') }
  ];

  for (const { name, method, path, call } of publicCalls) {
    it(`${name} stays public even with a stored session`, () => {
      call().subscribe();
      const request = http.expectOne(r => r.url === `${environment.apiUrl}${path}`);
      expect(request.request.method).toBe(method);
      expect(request.request.headers.has('Authorization')).toBeFalse();
      expect(request.request.context.get(WITH_SESSION)).toBeFalse();
      request.flush(request.request.responseType === 'text' ? 'OK' : []);
    });
  }

  for (const session of ['missing', 'malformed', 'expired']) {
    it(`keeps the getFantasyElection guard for a ${session} session`, () => {
      if (session === 'missing') localStorage.removeItem('auth');
      else localStorage.setItem('auth', session === 'expired' ? jwt(Date.now() / 1000 - 300) : 'broken');
      const error = jasmine.createSpy('error');
      const next = jasmine.createSpy('next');
      TestBed.inject(FantasyApiService).getFantasyElection(12).subscribe({ next, error });
      expect(error).toHaveBeenCalled();
      expect(next).not.toHaveBeenCalled();
      http.expectNone(() => true);
    });
  }
});
