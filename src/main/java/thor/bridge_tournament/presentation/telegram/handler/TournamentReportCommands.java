package thor.bridge_tournament.presentation.telegram.handler;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserTournamentContextDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentChoiceDto;
import thor.bridge_tournament.core.port.input.TournamentResultService;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMenu;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.TournamentChoiceInput;
import thor.bridge_tournament.presentation.telegram.session.TournamentResultsSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

@Configuration(proxyBeanMethods = false)
public class TournamentReportCommands {
    @Bean
    public CommandHandler pairResults(TournamentResultService service, HtmlProtocolCreator creator, UserIdentityService identities) {
        return new ReportHandler(TelegramCommand.PAIR_RESULTS, "Результаты турнира", identities,
                service::getTournamentChoices, (userId, tournamentId, update) ->
                new TournamentResultsSession(service, creator, userId, tournamentId, update));
    }

    @Bean
    public CommandHandler teamResults(TournamentTeamService service, HtmlProtocolCreator creator, UserIdentityService identities) {
        return new ReportHandler(TelegramCommand.TEAM_RESULTS, "Командные результаты", identities,
                service::getTournamentChoices, (userId, tournamentId, update) ->
                new TournamentResultsSession(service, creator, userId, tournamentId, update));
    }

    private record ReportHandler(TelegramCommand command, String title, UserIdentityService identities,
                                 Function<UUID, List<TournamentChoiceDto>> choices, ResultSessionFactory factory) implements CommandHandler {
        @Override
        public TelegramCommand getCommand() {
            return command;
        }

        @Override
        public String getDescription() {
            return title;
        }

        @Override
        public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
            ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, TelegramUtils.getUser(update).getId().toString());
            UserTournamentContextDto context = identities.getTournamentContexts(List.of(identity))
                    .getOrDefault(identity, UserTournamentContextDto.unregistered());
            List<UUID> tournaments = context.userId() != null && context.userId().equals(userId)
                    ? TournamentMenu.reportTournamentIds(context, command) : List.of();
            if (tournaments.isEmpty()) return unavailable(update, client);
            if (tournaments.size() == 1) return Optional.of(open(update, client, userId, tournaments.getFirst()));

            List<TournamentChoiceDto> available = choices.apply(userId).stream().filter(choice -> tournaments.contains(choice.id())).toList();
            if (available.isEmpty()) return unavailable(update, client);
            if (available.size() == 1) return Optional.of(open(update, client, userId, available.getFirst().id()));
            return TournamentChoiceInput.open(available, update, client, (selected, activeClient) ->
                    open(update, activeClient, userId, selected.orElseThrow().id()));
        }

        private TournamentResultsSession open(Update update, TelegramClient client, UUID userId, UUID tournamentId)
                throws TelegramApiException {
            TournamentResultsSession session = factory.create(userId, tournamentId, update);
            session.sendScoringPrompt(client);
            return session;
        }

        private Optional<UserSession> unavailable(Update update, TelegramClient client) throws TelegramApiException {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "Для текущего турнира этот отчёт сейчас недоступен.");
            return Optional.empty();
        }
    }

    @FunctionalInterface
    private interface ResultSessionFactory {
        public TournamentResultsSession create(UUID userId, UUID tournamentId, Update update);
    }
}
