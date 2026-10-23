package thor.bridge_tournament.infrastructure;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.mockito.Mockito.*;

class AfterCommitDeliveryTests {
    private final TransactionalManagerImpl transactions = new TransactionalManagerImpl(mock(TransactionTemplate.class));

    @AfterEach
    void clearThreadState() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void deferredDeliveryRunsOnlyAfterCommit() {
        var send = mock(Runnable.class);
        TransactionSynchronizationManager.initSynchronization();
        transactions.afterCommit(send);
        verifyNoInteractions(send);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(send).run();
    }

    @Test
    void rollbackDiscardsDelivery() {
        var send = mock(Runnable.class);
        TransactionSynchronizationManager.initSynchronization();
        transactions.afterCommit(send);
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verifyNoInteractions(send);
    }
}
