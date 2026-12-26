package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.port.input.TournamentService.PairRegistrationResult;
import thor.bridge_tournament.core.port.input.UserService;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentUserSelectionData;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentUserSelectionData.Action;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentDirectorSelectionState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentRegistrationState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentPairManagementState;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.TournamentPlayerReplacementState;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

public class TournamentUserSelectionSession extends AbstractSessionWithState<TournamentUserSelectionData> {
    private final TournamentService tournaments;
    private final UserService users;
    private final UUID userId;
    private final long telegramUserId;
    private final long chatId;
    private boolean applied;
    private PairRegistrationResult registration;
    private List<UserDto> removedUsers = List.of();

    private TournamentUserSelectionSession(TournamentService tournaments, UserService users, UUID userId, Update update,
                                           TelegramClient client, TournamentUserSelectionData data) {
        super(switch (data.getAction()) {
            case DIRECTOR -> new TournamentDirectorSelectionState(users, userId);
            case PLAYER, PAIR -> new TournamentRegistrationState(tournaments, users);
            case DIRECTOR_PAIR, REMOVE_PLAYER -> new TournamentPairManagementState(tournaments, users, userId);
            case CHANGE_PLAYER -> new TournamentPlayerReplacementState(tournaments, users, userId);
        }, update, client, data);
        this.tournaments = tournaments;
        this.users = users;
        this.userId = userId;
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        return super.handleMessage(update, client);
    }

    public static Optional<UserSession> open(TournamentService tournaments, UserService users, UUID userId,
                                              Action action, Update update, TelegramClient client) throws TelegramApiException {
        if (action == Action.PLAYER || action == Action.PAIR) {
            UserDto initiator = users.getAllPlayers().stream().filter(user -> user.id().equals(userId)).findFirst().orElseThrow();
            var data = new TournamentUserSelectionData(action, List.of());
            data.getSelected().add(initiator);
            return Optional.of(new TournamentUserSelectionSession(tournaments, users, userId, update, client, data));
        }
        TournamentUserSelectionData data = new TournamentUserSelectionData(action, List.of());
        try {
            if (action == Action.DIRECTOR_PAIR || action == Action.DIRECTOR) {
                data.setRegistrationTournamentId(tournaments.getAllPlayers(userId).tournamentId());
            } else {
                tournaments.getTds(userId);
            }
        } catch (TournamentNotFoundException e) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update),
                    "Эта команда доступна создателю или судье своего текущего турнира.");
            return Optional.empty();
        }
        if (action == Action.CHANGE_PLAYER) {
            CurrentTournamentsDto.TournamentDetails current = tournaments.getCurrentTournaments(userId).directorTournament();
            if (current == null) {
                throw new TournamentNotFoundException(userId, TournamentNotFoundException.Role.DIRECTOR);
            }
            if (current.tournament().status() == TournamentStatus.FINISHED) {
                throw new TournamentStateException(current.tournament().id(), current.tournament().status(),
                        TournamentStateException.Operation.REPLACE_PLAYER);
            }
            data.setRegistrationTournamentId(current.tournament().id());
        }
        return Optional.of(new TournamentUserSelectionSession(tournaments, users, userId, update, client, data));
    }

    @Override
    protected void finishInteractiveChain(long chatId, TelegramClient client) throws TelegramApiException {
        TournamentUserSelectionData data = getData();
        if (data.isCancelled()) {
            TournamentMessages.send(client, chatId, "Действие отменено.");
            return;
        }
        if (data.isBindingRestored()) {
            TournamentMessages.send(client, chatId, "Привязка турнира восстановлена.");
            return;
        }
        UserDto first = data.getSelected().getFirst();
        if (!applied) {
            try {
                switch (data.getAction()) {
                    case DIRECTOR -> tournaments.inviteTournamentDirector(userId, first.id(), data.getRegistrationTournamentId());
                    case PLAYER, PAIR -> {
                        if (data.getNewPartner() != null) {
                            UserDto profile = data.getNewPartner();
                            UUID partnerId = tournaments.registerPartnerAndJoin(data.getRegistrationTournamentId(), userId, profile);
                            data.getSelected().add(new UserDto(partnerId, null, profile.name(), profile.surname(), profile.sportCategory(),
                                    false, data.getRegistrationTournamentId()));
                        } else {
                            UUID partnerId = data.getAction() == Action.PAIR ? data.getSelected().getLast().id() : null;
                            if (data.getRegistrationTournamentId() != null) tournaments.joinTournament(data.getRegistrationTournamentId(), userId, partnerId);
                            else if (partnerId == null) tournaments.addPlayer(data.getDirector().id(), userId);
                            else tournaments.addPair(data.getDirector().id(), userId, partnerId);
                        }
                    }
                    case DIRECTOR_PAIR -> {
                        UserDto second = data.getSelected().getLast();
                        if (data.getRegistrationTournamentId() != null || first.id() == null || second.id() == null) {
                            registration = tournaments.addPairWithRegistration(userId, data.getRegistrationTournamentId(), first, second);
                        } else {
                            registration = tournaments.addPair(userId, first.id(), second.id());
                        }
                    }
                    case REMOVE_PLAYER -> removedUsers = tournaments.removePlayer(userId, data.getPlayerRemoval());
                    case CHANGE_PLAYER -> tournaments.changePlayer(userId, first.id(), data.getSelected().getLast().id());
                }
            } catch (DomainException e) {
                if (data.getAction() == Action.DIRECTOR) {
                    data.getSelected().clear();
                    updateState(new TournamentDirectorSelectionState(users, userId));
                } else if (data.getAction() == Action.DIRECTOR_PAIR || data.getAction() == Action.REMOVE_PLAYER) {
                    data.getSelected().clear();
                    data.setPlayerRemoval(null);
                    updateState(new TournamentPairManagementState(tournaments, users, userId));
                } else if (data.getAction() == Action.CHANGE_PLAYER) {
                    data.getSelected().clear();
                    updateState(new TournamentPlayerReplacementState(tournaments, users, userId));
                } else if (data.getAction() == Action.PLAYER || data.getAction() == Action.PAIR) {
                    data.setDirector(null);
                    data.setTournament(null);
                    data.setRegistrationTournamentId(null);
                    data.setNewPartner(null);
                    data.getSelected().subList(1, data.getSelected().size()).clear();
                    updateState(new TournamentRegistrationState(tournaments, users));
                }
                throw e;
            }
            // Retrying a failed Telegram reply must not repeat the database operation.
            applied = true;
        }
        String message = switch (data.getAction()) {
            case DIRECTOR -> "Судья добавлен: " + TournamentMessages.user(first)
                    + ". Если у судьи подключён Telegram, он сможет принять приглашение сменить турнир.";
            case PLAYER -> "Вы записаны в " + registrationTarget(data) + ".";
            case PAIR -> "Вы и " + TournamentMessages.user(data.getSelected().getLast())
                    + " записаны парой в " + registrationTarget(data) + ".";
            case DIRECTOR_PAIR -> registration != null && registration.alreadyRegistered()
                    ? "Пара уже записана. Турнир выбран в Telegram у игроков: " + registration.restoredBindings() + " из 2."
                    : "Пара добавлена в ваш турнир: " + TournamentMessages.user(first)
                        + " — " + TournamentMessages.user(data.getSelected().getLast());
            case REMOVE_PLAYER -> (removedUsers.size() == 1 ? "Из турнира удалён игрок без пары: " : "Из турнира удалена пара: ")
                    + removedUsers.stream().map(TournamentMessages::user).collect(Collectors.joining(" — "));
            case CHANGE_PLAYER -> "Игрок заменён: " + TournamentMessages.user(first)
                    + " → " + TournamentMessages.user(data.getSelected().getLast());
        };
        TournamentMessages.send(client, chatId, message);
    }

    private String registrationTarget(TournamentUserSelectionData data) {
        return data.getTournament() != null ? "турнир «" + data.getTournament().name() + "»"
                : "турнир судьи " + TournamentMessages.user(data.getDirector());
    }
}
