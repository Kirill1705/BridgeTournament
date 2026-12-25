package thor.bridge_tournament.infrastructure;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import thor.bridge_tournament.core.port.output.ConfirmationSender;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class ConfirmationSenderImpl implements ConfirmationSender {
    private final ApplicationEventPublisher events;

    @Override
    public void inviteDirector(DirectorInvitation invitation) {
        events.publishEvent(invitation);
    }

    @Override
    public void oddNumberOfPlayers(UUID userId, String tournamentName) {

    }
}
