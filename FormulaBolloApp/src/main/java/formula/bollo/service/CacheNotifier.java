package formula.bollo.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import formula.bollo.config.WebSocketConfig;
import lombok.extern.slf4j.Slf4j;

/**
 * Publica una nueva versión de la caché de los clientes: la sube en la base de datos y avisa por
 * WebSocket a los navegadores conectados para que vacíen su caché local.
 */
@Slf4j
@Service
public class CacheNotifier {

    private final CacheService cacheService;
    private final WebSocketConfig.CacheWebSocketHandler cacheWebSocketHandler;

    public CacheNotifier(CacheService cacheService, WebSocketConfig.CacheWebSocketHandler cacheWebSocketHandler) {
        this.cacheService = cacheService;
        this.cacheWebSocketHandler = cacheWebSocketHandler;
    }

    public void publish() {
        cacheService.incrementVersion();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    try {
                        cacheWebSocketHandler.checkAndNotify();
                    } catch (RuntimeException e) {
                        log.error("No se pudo notificar la nueva version de la cache tras el commit", e);
                    }
                }
            });
        } else {
            cacheWebSocketHandler.checkAndNotify();
        }
    }
}
