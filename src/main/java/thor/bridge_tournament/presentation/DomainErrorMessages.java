package thor.bridge_tournament.presentation;

import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.exception.*;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;

import java.util.stream.Collectors;

public final class DomainErrorMessages {
    private static final String TOURNAMENT_ALREADY_FINISHED = "Турнир уже завершён.";

    private DomainErrorMessages() {}

    public static String describe(DomainException error) {
        return switch (error) {
            case TournamentStateException state -> tournamentState(state);
            case TournamentModeException mode -> switch (mode.getRequirement()) {
                case MOVEMENT -> "Эта операция доступна только в турнире с движением.";
                case FREE_MOVEMENT -> "Эта операция доступна только в турнире без движения.";
                case TEAM_MOVEMENT -> "Турнир уже запущен с парным движением. Командный зачёт для него недоступен.";
                case TEAMS_ENABLED -> "В турнире не включена поддержка команд. Судья может включить её в настройках турнира.";
            };
            case TournamentAccessException access -> switch (access.getReason()) {
                case DIRECTOR_REQUIRED -> "Эта операция доступна только судье турнира.";
                case PARTICIPANT_REQUIRED -> "Просматривать и редактировать расклад могут участники и судьи турнира.";
                case FINISHED_HANDS_DIRECTOR_ONLY -> "После завершения турнира заполнить отсутствующие руки может только судья.";
                case RESULTS_NOT_PUBLISHED -> "Результаты и протоколы будут доступны игрокам после публикации предварительных результатов.";
                case PERSONAL_RESULTS_NOT_PUBLISHED -> "Персональные результаты будут доступны после публикации предварительных результатов.";
                case BOARD_NOT_PLAYED -> "Вы ещё не играли эту сдачу. Протокол будет доступен после игры или завершения турнира.";
                case OPPONENT_REQUIRED_FOR_CONFIRMATION -> "Подтвердить или отклонить результат могут только соперники автора.";
                case OWN_PAIR_REQUIRED -> "При записи команды одна из пар должна быть вашей.";
            };
            case TournamentSelectionChangedException ignored -> "Текущий турнир изменился. Откройте команду заново.";
            case TournamentParticipationException participation -> switch (participation.getReason()) {
                case ALREADY_REGISTERED -> "Вы уже записаны в этот турнир.";
                case PLAYER_ALREADY_PAIRED -> "Один из игроков уже состоит в паре этого турнира.";
                case PLAYER_NOT_PARTICIPATING -> "Этот игрок больше не участвует в турнире.";
                case REPLACEMENT_ALREADY_PARTICIPATING -> "Новый игрок уже участвует в этом турнире.";
                case PAIR_REQUIRED -> "Для этой операции нужно состоять в паре турнира.";
                case PAIR_REMOVED -> "Ваша пара больше не участвует в турнире.";
                case OPPONENTS_NOT_PAIRED -> "Выберите игроков из двух разных пар текущего турнира.";
                case NOT_ENOUGH_PAIRS -> "Для начала турнира с движением нужны хотя бы две пары.";
                case TOURNAMENT_SCOPED_PLAYER -> "Этот игрок доступен только в турнире, в котором его зарегистрировали.";
            };
            case TeamMembershipException membership -> switch (membership.getReason()) {
                case ALREADY_REGISTERED -> "Ваша пара уже состоит в команде.";
                case PAIR_ALREADY_IN_TEAM -> "Одна из пар уже состоит в команде. Выберите свободную пару.";
                case PAIR_NOT_IN_TEAM -> "Ваша пара не состоит в команде.";
                case TEAM_DISSOLVED -> "Выбранная команда уже распалась.";
            };
            case BoardEntryStateException entry -> switch (entry.getReason()) {
                case ALREADY_WRITTEN -> "Результат этой сдачи уже записан другим игроком или судьёй.";
                case PAIR_IN_ANOTHER_MEETING -> "На этой сдаче ваша пара уже играет с другими соперниками.";
                case OPPONENTS_IN_ANOTHER_MEETING -> "Пара соперников уже играет эту сдачу в другой встрече.";
                case SIDE_ALREADY_ASSIGNED -> "Выберите прежнюю сторону пары. Стороны задаются при первой записи встречи.";
                case MEETING_CHANGED -> "Состав встреч изменился. Начните судейский ввод заново.";
                case NO_MEETING_IN_SCHEDULE -> "В расписании выбранной пары нет этой сдачи.";
                case OTHER_PARTICIPANTS_IN_MEETING -> "Выберите игроков из двух пар, которые встречаются на этой сдаче.";
                case SCHEDULE_CONFLICT -> "Эта сдача уже назначена расписанием одной из пар. Выберите другую сдачу или соперников.";
                case NO_UNRECORDED_BOARDS -> "Для вашей пары больше нет незаписанных сдач в расписании.";
                case NO_RESULT_FOR_PAIR -> "У выбранной пары нет записанного результата этой сдачи.";
                case WITHDRAWAL_CHANGED -> "Результат уже изменён или удалён. Начните снятие сдачи заново.";
                case CONFIRMATION_STALE -> "Результат уже изменён. Используйте кнопки из нового запроса.";
                case LAST_ENTRY_CHANGED -> "Последний результат уже изменён. Откройте его для исправления заново.";
            };
            case BoardDealStateException deal -> switch (deal.getReason()) {
                case DEAL_CHANGED -> "Расклад изменился. Введите руку заново.";
                case TOURNAMENT_LINKS_CHANGED -> "Изменилась привязка сдачи к турниру. Откройте сдачу заново.";
                case COMPLETE_DEAL_REQUIRED -> "Для расчёта минимакса заполните все четыре руки.";
                case ALL_HANDS_PRESENT -> "В этой сдаче уже записаны все четыре руки.";
                case THREE_HANDS_REQUIRED -> "Для восстановления четвёртой руки сначала запишите три другие.";
            };
            case AccountLinkException link -> switch (link.getReason()) {
                case USERNAME_LINKED -> "Этот username уже связан с другим профилем. Обратитесь к администратору бота.";
                case PROVIDER_ALREADY_LINKED -> "У выбранного игрока уже есть привязка к этому сервису.";
                case ACCOUNT_LINKED -> "Этот аккаунт уже связан с другим профилем. Обратитесь к администратору бота.";
            };
            case LastBoardEntryNotFoundException entry -> entry.isRemoved()
                    ? "Последний результат удалён или отклонён. Введите его заново."
                    : "Сначала запишите результат сдачи, чтобы затем его исправить.";
            case InvalidBoardNumberException ignored -> "Введите положительный номер сдачи.";
            case InvalidTrickResultException result -> "Для этого контракта допустим результат от "
                    + result.getMinimum() + " до " + result.getMaximum() + ". Проверьте число взяток.";
            case InvalidHandException hand -> switch (hand.getReason()) {
                case CARD_COUNT -> "В руке должно быть ровно 13 разных карт.";
                case MISSING -> "Введите карты руки.";
                case SUITS -> "Укажите четыре масти через точку в порядке пики, червы, бубны, трефы.";
                case INVALID_RANK -> "Проверьте обозначение карты «" + hand.getCard() + "».";
                case DUPLICATE_CARD -> "Карта " + hand.getCard() + " указана в руке дважды.";
            };
            case PbnBoardFormatException pbn -> "Проверьте сдачу № " + pbn.getBoardNumber()
                    + " в файле PBN. " + describe(pbn.getProblem());
            case TournamentNotFoundException tournament -> switch (tournament.getRole()) {
                case DIRECTOR -> "У вас нет текущего турнира, в котором вы судья.";
                case PLAYER -> "Вы не записаны как игрок в текущий турнир.";
                case ANY -> "У вас нет текущего турнира.";
            };
            case TournamentEntryConflictException conflict -> conflictingMeetings(conflict);
            case BoardNotFoundException board -> "Сдача № " + board.getBoardNumber() + " не найдена.";
            case MovementNotFoundException ignored -> "Для этого числа пар и сдач нет подходящего движения. Измените параметры турнира.";
            case DealsUniqueMovementException movement -> "Пара " + movement.getPair() + " дважды играет сдачу № " + movement.getBoard() + ".";
            case PairTableUniqueException movement -> "В туре " + movement.getRound() + " пара " + movement.getPair() + " назначена сразу за два стола.";
            case PairUniqueMovementException movement -> "Пары " + movement.getFirst() + " и " + movement.getSecond() + " встречаются дважды.";
            case TheSameBoardInRoundException movement -> "Сдача № " + movement.getBoard() + " назначена на несколько столов в одном туре.";
            case TheSameTableInRoundException movement -> "В туре " + movement.getRound() + " на стол " + movement.getTable() + " назначены две встречи.";
            default -> error.getMessage();
        };
    }

    private static String tournamentState(TournamentStateException error) {
        TournamentStatus status = error.getStatus();
        return switch (error.getOperation()) {
            case START -> status == TournamentStatus.FINISHED ? TOURNAMENT_ALREADY_FINISHED : "Турнир уже начался.";
            case CANCEL_START -> "Отменить старт можно только в начавшемся турнире с движением до публикации результатов.";
            case PUBLISH_RESULTS -> switch (status) {
                case CREATED -> "Сначала запустите турнир.";
                case FINISHED -> TOURNAMENT_ALREADY_FINISHED;
                default -> "Предварительные результаты уже опубликованы.";
            };
            case FINISH -> switch (status) {
                case CREATED -> "Сначала запустите турнир, затем опубликуйте предварительные результаты.";
                case FINISHED -> TOURNAMENT_ALREADY_FINISHED;
                default -> "Чтобы завершить турнир, сначала опубликуйте предварительные результаты.";
            };
            case CHANGE_SETUP -> "Эта операция доступна до начала турнира.";
            case REQUIRE_STARTED -> "Турнир ещё не начался.";
            case REGISTER -> "Регистрация в этот турнир уже закрыта.";
            case LEAVE -> "На этом этапе покинуть турнир нельзя. Обратитесь к судье.";
            case CHANGE_PARTICIPANTS -> "После завершения турнира состав участников и судей закрыт для изменений.";
            case REPLACE_PLAYER -> "Заменить игрока можно до завершения турнира.";
            case ENTER_RESULT -> "Запись и исправление результатов закрыты. Турнир завершён.";
            case CORRECT_EXISTING_RESULT -> "В завершённом турнире судья может исправить только сохранённый результат встречи тех же пар.";
            case WITHDRAW_BOARD -> status == TournamentStatus.CREATED ? "Снимать сдачи можно после начала турнира."
                    : "Снятие сдач закрыто. Турнир завершён.";
            case CLEAR_DEAL -> "Сдача относится к завершённому турниру. Удаление рук и минимакса закрыто.";
            case OVERWRITE_HAND -> "В завершённом турнире судья может заполнить только отсутствующие руки.";
            case CONFIRM_STATUS_CHANGE -> "Турнир уже перешёл на другой этап. Откройте команду заново.";
        };
    }

    private static String conflictingMeetings(TournamentEntryConflictException error) {
        return "На сдаче " + error.getBoardNumber() + " выбранные пары уже участвуют в других встречах:\n\n"
                + error.getConflicts().stream().map(conflict -> "NS: " + pair(conflict.ns()) + "\nEW: " + pair(conflict.ew())
                        + "\nАвтор: " + (conflict.entry() == null ? "результат отсутствует" : user(conflict.entry().writer())))
                .collect(Collectors.joining("\n\n"));
    }

    private static String pair(PairDto pair) {
        return user(pair.firstPlayer()) + " — " + user(pair.secondPlayer());
    }

    private static String user(UserDto user) {
        return user.surname() + " " + user.name();
    }
}
