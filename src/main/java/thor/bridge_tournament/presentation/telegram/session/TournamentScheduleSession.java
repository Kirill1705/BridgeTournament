package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.input.TournamentScheduleService;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.AxisChange;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Edit;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.PairSwap;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.Schedule;
import thor.bridge_tournament.core.port.input.TournamentScheduleService.TemplateOption;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.PairSelectionInput;
import thor.bridge_tournament.presentation.telegram.session.state.tournament.SelectionButtons;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class TournamentScheduleSession implements UserSession {
    private static final String ALL = "all";
    private static final String ONLY = "only";
    private static final String CANCEL = "cancel";
    private static final String CONFIRM = "confirm";
    private static final String AUTO = "auto";
    private static final String BOARD_PROMPT = "Введите номер сдачи.";

    private final String token = UUID.randomUUID().toString().substring(0, 8) + ":schedule:";
    private final TournamentScheduleService service;
    private final UUID director;
    private final TelegramCommand action;
    private final Schedule schedule;
    private final long telegramId;
    private final long chatId;
    private final PairSelectionInput firstInput = new PairSelectionInput();
    private final PairSelectionInput secondInput = new PairSelectionInput();
    private final SelectionButtons<TemplateOption> templateInput = new SelectionButtons<>(
            TemplateOption::id, TemplateOption::buttonLabel, TemplateOption::label, "template");
    private final SelectionButtons<Integer> boardInput = new SelectionButtons<>(board -> board, Object::toString, "board");
    private Step step = Step.BOARD;
    private Integer boardNumber;
    private Integer table;
    private PairDto first;
    private PairDto second;
    private List<TemplateOption> templates = List.of();
    private Edit edit;
    private boolean chooseConflictPolicy;
    private AxisChange axes;
    private PairSwap swap;

    private TournamentScheduleSession(TournamentScheduleService service, UUID director, TelegramCommand action, Update update) {
        this.service = service;
        this.director = director;
        this.action = action;
        this.schedule = service.schedule(director);
        this.telegramId = TelegramUtils.getUser(update).getId();
        this.chatId = TelegramUtils.getChatId(update);
    }

    public static Optional<UserSession> open(TournamentScheduleService service, UUID director, TelegramCommand action,
                                             Update update, TelegramClient client) throws TelegramApiException {
        TournamentScheduleSession session = new TournamentScheduleSession(service, director, action, update);
        if (action == TelegramCommand.SWAP_PAIRS) {
            if (session.schedule.pairs().size() < 2 || session.schedule.boards().stream()
                    .noneMatch(row -> row.placement().round() > 0 && row.entryId() == null)) {
                TournamentMessages.send(client, session.chatId, "Для обмена нужны две пары и несыгранные встречи в расписании.");
                return Optional.empty();
            }
            session.step = Step.FIRST;
            session.firstInput.sendInfo(client, session.chatId, session.pairPrompt(false), session.candidates(null));
            return Optional.of(session);
        }
        if (action == TelegramCommand.CLEAR_MOVEMENT) {
            Edit edit = service.removeSchedule(director, session.schedule.tournamentId());
            return session.offerEdit(client, edit) ? Optional.empty() : Optional.of(session);
        }
        if (action == TelegramCommand.REMOVE_MEETING) {
            if (session.removableBoards().isEmpty()) {
                TournamentMessages.send(client, session.chatId, "В расписании нет встреч, которые можно удалить.");
                return Optional.empty();
            }
            session.boardInput.sendInfo(client, session.chatId, "Выберите или введите номер сдачи.", session.removableBoards());
        } else {
            TournamentMessages.send(client, session.chatId, action == TelegramCommand.PLAN_MOVEMENT
                    ? "Введите количество сдач." : BOARD_PROMPT);
        }
        return Optional.of(session);
    }

    @Override
    public boolean handleMessage(Update update, TelegramClient client) {
        if (TelegramUtils.getUser(update).getId() != telegramId || TelegramUtils.getChatId(update) != chatId) return false;
        try {
            return switch (step) {
                case BOARD -> chooseBoard(update, client);
                case TEMPLATE -> chooseTemplate(update, client);
                case FIRST, SECOND -> choosePair(update, client);
                case TABLE -> chooseTable(update, client);
                case ROUND -> chooseRound(update, client);
                case CONFIRM_EDIT -> confirmEdit(update, client);
                case CONFIRM_AXES -> confirmAxes(update, client);
                case CONFIRM_PAIRS -> confirmPairs(update, client);
            };
        } catch (TelegramApiException error) {
            throw new RuntimeException(error);
        }
    }

    private boolean chooseBoard(Update update, TelegramClient client) throws TelegramApiException {
        Integer selected;
        if (action == TelegramCommand.REMOVE_MEETING && update.hasCallbackQuery()) {
            List<Integer> candidates = removableBoards();
            SelectionButtons.Selection<Integer> selection = boardInput.handle(update, client, candidates);
            if (selection.cancelled()) return true;
            selected = selection.value();
            if (selected == null) {
                boardInput.sendInfo(client, chatId, "Выберите или введите номер сдачи.", candidates);
                return false;
            }
        } else {
            selected = positiveNumber(update, client, action == TelegramCommand.PLAN_MOVEMENT ? "количество сдач" : "номер сдачи");
            if (selected == null) return false;
        }
        boardNumber = selected;
        if (action == TelegramCommand.PLAN_MOVEMENT) {
            templates = service.templates(director, schedule.tournamentId(), boardNumber);
            if (templates.isEmpty()) {
                TournamentMessages.send(client, chatId, "Для этого числа сдач и состава турнира шаблонов нет. Введите другое количество сдач.");
                return false;
            }
            step = Step.TEMPLATE;
            templateInput.sendInfo(client, chatId, "Выберите шаблон движения.", templates);
            return false;
        }
        List<PairDto> candidates = candidates(null);
        if (candidates.isEmpty()) {
            TournamentMessages.send(client, chatId, "Для этой сдачи нет доступных пар. Введите другой номер сдачи.");
            return false;
        }
        step = Step.FIRST;
        firstInput.sendInfo(client, chatId, pairPrompt(false), candidates);
        return false;
    }

    private boolean chooseTemplate(Update update, TelegramClient client) throws TelegramApiException {
        SelectionButtons.Selection<TemplateOption> selection = templateInput.handle(update, client, templates);
        if (selection.cancelled()) return true;
        if (selection.value() == null) {
            templateInput.sendInfo(client, chatId, "Выберите шаблон движения.", templates);
            return false;
        }
        return offerEdit(client, service.planTemplate(director, schedule.tournamentId(), boardNumber, selection.value().id()));
    }

    private boolean choosePair(Update update, TelegramClient client) throws TelegramApiException {
        boolean choosingSecond = step == Step.SECOND;
        PairSelectionInput input = choosingSecond ? secondInput : firstInput;
        List<PairDto> candidates = candidates(choosingSecond ? first : null);
        SelectionButtons.Selection<PairDto> selected = input.handle(update, client, candidates);
        if (selected.cancelled()) return true;
        if (selected.value() == null) {
            input.sendInfo(client, chatId, pairPrompt(choosingSecond), candidates);
            return false;
        }
        if (!choosingSecond) {
            first = selected.value();
            step = Step.SECOND;
            secondInput.sendInfo(client, chatId, pairPrompt(true), candidates(first));
            return false;
        }
        second = selected.value();
        return switch (action) {
            case REMOVE_MEETING -> offerEdit(client, service.removeMeeting(director, schedule.tournamentId(),
                    boardNumber, first.id(), second.id()));
            case SWAP_AXES -> offerAxes(client);
            case SWAP_PAIRS -> offerPairs(client);
            default -> {
                step = Step.TABLE;
                TournamentMessages.send(client, chatId, "Введите номер стола.");
                yield false;
            }
        };
    }

    private boolean chooseTable(Update update, TelegramClient client) throws TelegramApiException {
        table = positiveNumber(update, client, "номер стола");
        if (table == null) return false;
        step = Step.ROUND;
        sendButtons(client, "Введите номер тура или выберите «Автоматически». Бот сначала ищет подходящий тур в расписании.",
                button("Автоматически", AUTO));
        return false;
    }

    private boolean chooseRound(Update update, TelegramClient client) throws TelegramApiException {
        Integer round = null;
        if (update.hasCallbackQuery()) {
            if (!AUTO.equals(callback(update, client))) return false;
        } else {
            round = positiveNumber(update, client, "номер тура");
            if (round == null) return false;
        }
        return offerEdit(client, service.planMeeting(director, schedule.tournamentId(), boardNumber,
                first.id(), second.id(), table, round));
    }

    private List<Integer> removableBoards() {
        return removableMeetings().stream().map(Placement::board).distinct().sorted().toList();
    }

    private List<Placement> removableMeetings() {
        return schedule.boards().stream().filter(board -> !board.played() && board.placement().round() > 0)
                .map(ScheduledBoard::placement).toList();
    }

    private List<PairDto> candidates(PairDto selected) {
        if (action == TelegramCommand.REMOVE_MEETING) {
            List<UUID> ids = removableMeetings().stream().filter(slot -> slot.board() == boardNumber)
                    .filter(slot -> selected == null || selected.id().equals(slot.ns()))
                    .map(slot -> selected == null ? slot.ns() : slot.ew()).distinct().toList();
            return schedule.knownPairs().stream().filter(pair -> ids.contains(pair.id())).toList();
        }
        if (action == TelegramCommand.SWAP_AXES || action == TelegramCommand.SWAP_PAIRS) {
            List<PairDto> pairs = action == TelegramCommand.SWAP_PAIRS ? schedule.pairs() : schedule.knownPairs();
            return pairs.stream().filter(pair -> selected == null || !pair.id().equals(selected.id())).toList();
        }
        List<UUID> played = schedule.boards().stream().filter(ScheduledBoard::played)
                .filter(slot -> slot.placement().board() == boardNumber).flatMap(slot -> slot.players().stream()).distinct().toList();
        return schedule.pairs().stream().filter(pair -> selected == null || !pair.id().equals(selected.id()))
                .filter(pair -> !played.contains(pair.firstPlayer().id()) && !played.contains(pair.secondPlayer().id())).toList();
    }

    private String pairPrompt(boolean secondPair) {
        if (action == TelegramCommand.SWAP_AXES || action == TelegramCommand.SWAP_PAIRS) {
            return secondPair ? "Выберите вторую пару." : "Выберите первую пару.";
        }
        return secondPair ? "Выберите пару EW." : "Выберите пару NS.";
    }

    private boolean offerEdit(TelegramClient client, Edit preview) throws TelegramApiException {
        edit = preview;
        step = Step.CONFIRM_EDIT;
        boolean deleting = action == TelegramCommand.CLEAR_MOVEMENT || action == TelegramCommand.REMOVE_MEETING;
        if (deleting && edit.conflicts().isEmpty()) {
            TournamentMessages.send(client, chatId, "В расписании нет встреч, которые можно удалить.");
            return true;
        }
        if (deleting && drafts(edit.conflicts()) > 0) {
            sendButtons(client, "Вместе со встречами будут удалены черновики результатов (" + drafts(edit.conflicts()) + ").",
                    button("Подтвердить", CONFIRM), button("Отмена", CANCEL));
            return false;
        }
        chooseConflictPolicy = !deleting && (!edit.conflicts().isEmpty() || edit.skipped() > 0);
        String warning = edit.repeatedOpponents() ? "\nНекоторые пары встретятся повторно в других турах." : "";
        if (chooseConflictPolicy) {
            sendButtons(client, "Найдены конфликты с расписанием или результатами."
                            + "\nСдач нового шаблона, которые будут пропущены: " + edit.skipped()
                            + "\nУдаление всех остальных встреч затронет черновиков: " + drafts(edit.allRemovals())
                            + "\nУдаление только конфликтующих встреч затронет черновиков: " + drafts(edit.conflicts()) + warning,
                    button("Отмена", CANCEL), button("Очистить остальные", ALL),
                    button("Только конфликтные", ONLY));
            return false;
        }
        if (edit.repeatedOpponents()) {
            sendButtons(client, warning.strip(), button("Подтвердить", CONFIRM), button("Отмена", CANCEL));
            return false;
        }
        return applyEdit(client, false);
    }

    private boolean confirmEdit(Update update, TelegramClient client) throws TelegramApiException {
        String choice = callback(update, client);
        if (CANCEL.equals(choice)) return true;
        if (chooseConflictPolicy && ALL.equals(choice)) return applyEdit(client, true);
        if (chooseConflictPolicy ? ONLY.equals(choice) : CONFIRM.equals(choice)) return applyEdit(client, false);
        return false;
    }

    private boolean applyEdit(TelegramClient client, boolean clearAll) throws TelegramApiException {
        service.apply(director, edit, clearAll);
        List<ScheduledBoard> removals = clearAll ? edit.allRemovals() : edit.conflicts();
        String text = "Расписание обновлено."
                + "\nНазначено сдач на столах: " + edit.additions().size()
                + "\nСнято назначений: " + removals.size();
        if (edit.skipped() > 0) text += "\nПропущено из-за записанных результатов: " + edit.skipped();
        if (action == TelegramCommand.ADD_MEETING && edit.additions().size() == 1) {
            text += "\nТур встречи: " + edit.additions().getFirst().round();
        }
        TournamentMessages.send(client, chatId, text);
        if (edit.additions().stream().anyMatch(Placement::team)) sendTeamPlan(client);
        return true;
    }

    private void sendTeamPlan(TelegramClient client) throws TelegramApiException {
        List<String> lines = new ArrayList<>();
        lines.add("Назначения сдач для командного движения");
        edit.additions().stream().filter(Placement::team)
                .collect(java.util.stream.Collectors.groupingBy(slot -> "Тур " + slot.round() + ", стол " + (slot.table() + 1),
                        java.util.LinkedHashMap::new, java.util.stream.Collectors.mapping(Placement::board, java.util.stream.Collectors.toList())))
                .forEach((label, boards) -> lines.add(label + " · сдачи " + boards.stream().map(Object::toString)
                        .collect(java.util.stream.Collectors.joining(", "))));
        TournamentMessages.sendLines(client, chatId, lines);
    }

    private boolean offerPairs(TelegramClient client) throws TelegramApiException {
        swap = service.planPairSwap(director, schedule.tournamentId(), first.id(), second.id());
        step = Step.CONFIRM_PAIRS;
        String text = "Поменять пары местами в расписании?\n" + PairSelectionInput.label(first)
                + " ⇄ " + PairSelectionInput.label(second) + "\n\nИзменится назначений: " + swap.after().size()
                + ". Туры — " + swap.after().stream().map(Placement::round).distinct().sorted().map(Object::toString)
                .collect(java.util.stream.Collectors.joining(", "))
                + ".\nСохранится результатов и черновиков: " + swap.unchanged() + ".";
        for (String warning : swap.warnings()) text += "\n\n⚠ " + warning;
        sendButtons(client, text, button("Поменять пары", CONFIRM), button("Отмена", CANCEL));
        return false;
    }

    private boolean confirmPairs(Update update, TelegramClient client) throws TelegramApiException {
        String choice = callback(update, client);
        if (CANCEL.equals(choice)) return true;
        if (!CONFIRM.equals(choice)) return false;
        service.swapPairs(director, swap);
        TournamentMessages.send(client, chatId, "Пары поменялись местами. Изменено назначений: " + swap.after().size() + ".");
        return true;
    }

    private boolean offerAxes(TelegramClient client) throws TelegramApiException {
        axes = service.findAxes(director, schedule.tournamentId(), boardNumber, first.id(), second.id());
        if (axes.planned() == null && axes.recorded() == null) {
            TournamentMessages.send(client, chatId, "Для этих пар на сдаче " + boardNumber + " нет встречи или утверждённого результата.");
            return true;
        }
        step = Step.CONFIRM_AXES;
        String found = "Сдача " + boardNumber;
        if (axes.planned() != null) {
            Placement plan = axes.planned().placement();
            found += "\nРасписание · тур " + plan.round() + ", стол " + (plan.table() + 1) + "\n" + sides(plan);
        }
        if (axes.recorded() != null) {
            found += "\nУтверждённый результат\n" + sides(axes.recorded().placement());
        }
        sendButtons(client, found + "\n\nПоменять пары местами?", button("Подтвердить", CONFIRM), button("Отмена", CANCEL));
        return false;
    }

    private String sides(Placement placement) {
        boolean firstIsNs = first.id().equals(placement.ns());
        return "NS: " + PairSelectionInput.label(firstIsNs ? first : second)
                + "\nEW: " + PairSelectionInput.label(firstIsNs ? second : first);
    }

    private boolean confirmAxes(Update update, TelegramClient client) throws TelegramApiException {
        String choice = callback(update, client);
        if (CANCEL.equals(choice)) return true;
        if (!CONFIRM.equals(choice)) return false;
        service.swapAxes(director, axes);
        TournamentMessages.send(client, chatId, "Оси на сдаче " + boardNumber + " поменялись.");
        return true;
    }

    private long drafts(List<ScheduledBoard> candidates) {
        return candidates.stream().filter(ScheduledBoard::draft).count();
    }

    private Integer positiveNumber(Update update, TelegramClient client, String field) throws TelegramApiException {
        if (!update.hasMessage() || !update.getMessage().hasText()) return null;
        try {
            int value = Integer.parseInt(update.getMessage().getText().strip());
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
        }
        TournamentMessages.send(client, chatId, "Введите " + field + " положительным целым числом.");
        return null;
    }

    private String callback(Update update, TelegramClient client) throws TelegramApiException {
        if (!update.hasCallbackQuery()) return null;
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
        String value = update.getCallbackQuery().getData();
        return value != null && value.startsWith(token) ? value.substring(token.length()) : null;
    }

    private InlineKeyboardRow button(String text, String action) {
        return new InlineKeyboardRow(InlineKeyboardButton.builder().text(text).callbackData(token + action).build());
    }

    private void sendButtons(TelegramClient client, String text, InlineKeyboardRow... buttons) throws TelegramApiException {
        client.execute(SendMessage.builder().chatId(chatId).text(text)
                .replyMarkup(InlineKeyboardMarkup.builder().keyboard(List.of(buttons)).build()).build());
    }

    private enum Step {
        BOARD, TEMPLATE, FIRST, SECOND, TABLE, ROUND, CONFIRM_EDIT, CONFIRM_AXES, CONFIRM_PAIRS
    }
}
