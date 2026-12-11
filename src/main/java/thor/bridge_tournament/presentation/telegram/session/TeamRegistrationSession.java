package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.input.TournamentTeamService;
import thor.bridge_tournament.core.port.input.TournamentTeamService.RegistrationOptions;
import thor.bridge_tournament.core.port.input.TournamentTeamService.Role;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public class TeamRegistrationSession implements UserSession {
    private final TournamentTeamService service;
    private final UUID userId;
    private final Role role;
    private final UUID tournamentId;
    private final long telegramUserId;
    private final long chatId;
    private final boolean teamMovement;
    private List<PairDto> choices;
    private SelectionButtons<PairDto> selection = pairButtons();
    private UUID firstPairId;
    private UUID secondPairId;
    private String name;
    private String confirmation;
    private Set<UUID> conflicts = Set.of();
    private boolean finished;

    private TeamRegistrationSession(TournamentTeamService service, UUID userId, Role role, RegistrationOptions options, Update update) {
        this.service = service;
        this.userId = userId;
        this.role = role;
        this.tournamentId = options.tournamentId();
        this.telegramUserId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
        this.teamMovement = options.teamMovement();
        this.firstPairId = options.ownPairId();
        this.choices = options.pairs().stream().sorted(Comparator.comparing(PairSelectionInput::label, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public static Optional<UserSession> open(TournamentTeamService service, UUID userId, Role role,
                                            Update update, TelegramClient client) throws TelegramApiException {
        RegistrationOptions options = service.registrationOptions(userId, role);
        int required = role == Role.DIRECTOR ? 2 : 1;
        if (options.pairs().size() < required) {
            TournamentMessages.send(client, TelegramUtils.getChatId(update), "В турнире недостаточно доступных пар для создания команды.");
            return Optional.empty();
        }
        TeamRegistrationSession session = new TeamRegistrationSession(service, userId, role, options, update);
        session.promptPairs(client);
        return Optional.of(session);
    }

    @Override
    public synchronized boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramUserId || TelegramUtils.getChatId(update) != chatId) {
            return false;
        }
        try {
            if (finished) {
                return true;
            }
            if (confirmation != null) {
                return confirm(update, client);
            }
            if (secondPairId == null) {
                return selectPair(update, client);
            }
            if (update.hasMessage() && update.getMessage().hasText()) {
                name = update.getMessage().getText().strip();
                return register(client, Set.of());
            }
            return false;
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private void promptPairs(TelegramClient client) throws TelegramApiException {
        String prompt = firstPairId == null ? "Выберите первую пару команды." : "Выберите вторую пару команды.";
        if (firstPairId == null && teamMovement) prompt = TournamentMessages.TEAM_MOVEMENT_CHANGE_WARNING + prompt;
        selection.sendInfo(client, chatId, prompt, choices);
    }

    private boolean selectPair(Update update, TelegramClient client) throws TelegramApiException {
        if (!selection.handles(update)) {
            return false;
        }
        SelectionButtons.Selection<PairDto> selected = selection.handle(update, client, choices);
        if (selected.cancelled()) {
            return true;
        }
        if (selected.value() == null) {
            promptPairs(client);
        } else if (firstPairId == null) {
            firstPairId = selected.value().id();
            choices = choices.stream().filter(pair -> !pair.id().equals(firstPairId)).toList();
            selection = pairButtons();
            promptPairs(client);
        } else {
            secondPairId = selected.value().id();
            TournamentMessages.send(client, chatId, "Введите название команды.");
        }
        return false;
    }

    private boolean confirm(Update update, TelegramClient client) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            return false;
        }
        String callback = update.getCallbackQuery().getData();
        boolean accepted = (confirmation + "yes").equals(callback);
        if (!accepted && !(confirmation + "no").equals(callback)) {
            return false;
        }
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
        if (accepted) {
            return register(client, conflicts);
        }
        finished = true;
        TournamentMessages.send(client, chatId, "Создание команды отменено.");
        return true;
    }

    private boolean register(TelegramClient client, Set<UUID> approved) throws TelegramApiException {
        List<TournamentTeamDto> pending = service.register(userId, role, tournamentId, firstPairId, secondPairId, name, approved);
        if (pending.isEmpty()) {
            finished = true;
            TournamentMessages.send(client, chatId, "Команда «" + name + "» записана.");
            return true;
        }
        confirmation = "team:" + UUID.randomUUID().toString().substring(0, 12) + ":";
        conflicts = pending.stream().map(TournamentTeamDto::id).collect(Collectors.toUnmodifiableSet());
        String names = pending.stream().map(TeamRegistrationSession::teamLabel).collect(Collectors.joining("\n"));
        InlineKeyboardRow buttons = new InlineKeyboardRow(
                InlineKeyboardButton.builder().text("Да").callbackData(confirmation + "yes").build(),
                InlineKeyboardButton.builder().text("Нет").callbackData(confirmation + "no").build());
        client.execute(SendMessage.builder().chatId(chatId)
                .text("При записи новой команды распадутся следующие команды. Продолжить?\n" + names)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(buttons)).build()).build());
        return false;
    }

    public static String teamLabel(TournamentTeamDto team) {
        return "«" + team.name() + "» (" + PairSelectionInput.label(team.firstPair())
                + ", " + PairSelectionInput.label(team.secondPair()) + ")";
    }

    private static SelectionButtons<PairDto> pairButtons() {
        return new SelectionButtons<>(PairDto::id, PairSelectionInput::label, "pair");
    }
}
