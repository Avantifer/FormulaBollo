package formula.bollo.service;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import formula.bollo.config.WebSocketConfig;

@ExtendWith(MockitoExtension.class)
class CacheNotifierTest {

    @Test
    void activeSynchronizationDefersOnlyTheNotificationUntilCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            cacheNotifier.publish();

            verify(cacheService).incrementVersion();
            verifyNoInteractions(cacheWebSocketHandler);
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            verify(cacheWebSocketHandler).checkAndNotify();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @InjectMocks
    private CacheNotifier cacheNotifier;

    @Mock
    private CacheService cacheService;

    @Mock
    private WebSocketConfig.CacheWebSocketHandler cacheWebSocketHandler;

    @Test
    void publishRaisesTheVersionBeforeNotifyingTheBrowsers() {
        cacheNotifier.publish();

        // Primero se sube la versión: si no, los navegadores recibirían la versión antigua.
        InOrder order = inOrder(cacheService, cacheWebSocketHandler);
        order.verify(cacheService).incrementVersion();
        order.verify(cacheWebSocketHandler).checkAndNotify();
    }
}
