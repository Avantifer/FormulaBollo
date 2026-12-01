import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { WebSocketSubjectConfig } from 'rxjs/webSocket';
import { CACHE_SOCKET_FACTORY, WebSocketService } from './websocket.service';

describe('Cache websocket silent opens', () => {
  let sockets: Subject<number>[];
  let configs: WebSocketSubjectConfig<number>[];
  let service: WebSocketService;

  beforeEach(() => {
    jasmine.clock().install();
    sockets = [];
    configs = [];
    TestBed.configureTestingModule({ providers: [{
      provide: CACHE_SOCKET_FACTORY,
      useValue: (config: WebSocketSubjectConfig<number>) => {
        configs.push(config);
        const socket = new Subject<number>();
        sockets.push(socket);
        return socket;
      }
    }] });
    service = TestBed.inject(WebSocketService);
  });

  afterEach(() => {
    service.closeConnection();
    jasmine.clock().uninstall();
  });

  for (const termination of ['close', 'error'] as const) {
    it(`keeps backing off after silent opens followed by ${termination} until the first message`, () => {
      const received = jasmine.createSpy('received version');
      service.getMessages().subscribe(received);
      const terminate = () => {
        if (termination === 'close') sockets.at(-1)!.complete();
        else sockets.at(-1)!.error('test disconnect');
      };

      for (const delay of [1000, 2000, 4000, 8000, 16000, 30000]) {
        const count = sockets.length;
        configs.at(-1)!.openObserver!.next!(new Event('open'));
        terminate();
        jasmine.clock().tick(delay - 1);
        expect(sockets.length).withContext(`silent ${termination}: wait the full ${delay}ms`).toBe(count);
        jasmine.clock().tick(1);
        expect(sockets.length).toBe(count + 1);
      }

      configs.at(-1)!.openObserver!.next!(new Event('open'));
      sockets.at(-1)!.next(42);
      expect(received).toHaveBeenCalledOnceWith(42);
      const count = sockets.length;
      terminate();
      jasmine.clock().tick(999);
      expect(sockets.length).toBe(count);
      jasmine.clock().tick(1);
      expect(sockets.length).withContext('first received message resets the delay to 1s').toBe(count + 1);
    });
  }
});
