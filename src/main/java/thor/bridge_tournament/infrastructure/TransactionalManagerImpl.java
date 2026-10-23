package thor.bridge_tournament.infrastructure;

import lombok.AllArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import thor.bridge_tournament.core.port.output.TransactionalManager;

import java.util.function.Supplier;

@AllArgsConstructor
@Component
public class TransactionalManagerImpl implements TransactionalManager {
    private final TransactionTemplate transactionTemplate;

    @Override
    public void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    @Override
    public <T> T executeTransactional(Supplier<T> action) {
        return transactionTemplate.execute(_ -> action.get());
    }

    @Override
    public void executeTransactional(Runnable action) {
        transactionTemplate.execute(_ -> {
            action.run();
            return null;
        });
    }
}
