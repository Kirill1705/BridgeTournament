package thor.bridge_tournament.localapi;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.PairBoardResult;
import thor.bridge_tournament.core.port.output.BoardResultSender;

import java.util.Collection;
import java.util.UUID;

@Component
@Profile(LocalApiApplication.PROFILE)
public class LocalBoardResultSender implements BoardResultSender {
    @Override public void sendMessage(UUID userId, String text) {}
    @Override public void sendMessage(Collection<UUID> userIds, String text) {}
    @Override public void sendProtocol(UUID userId, PairBoardResult result, boolean ownPairPoints) {}
    @Override public void requestConfirmation(UUID userId, PairBoardResult result) {}
    @Override public void sendFullResult(UUID userId, PairBoardResult result, boolean ownPairPoints) {}
    @Override public void sendRejection(UUID userId, BoardEntryDto entry) {}
}
