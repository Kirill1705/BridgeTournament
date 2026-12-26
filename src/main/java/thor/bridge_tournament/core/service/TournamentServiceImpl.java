package thor.bridge_tournament.core.service;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import thor.bridge_tournament.core.domain.board.Board;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.movement.AverageBoardSelector;
import thor.bridge_tournament.core.domain.movement.Movement;
import thor.bridge_tournament.core.domain.tournament.MovementType;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.domain.tournament.TournamentNode;
import thor.bridge_tournament.core.domain.tournament.TournamentStatus;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.domain.player.SportCategory;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.MovementNotFoundException;
import thor.bridge_tournament.core.exception.DomainConflictException;
import thor.bridge_tournament.core.exception.ResourceNotFoundException;
import thor.bridge_tournament.core.exception.TournamentAccessException;
import thor.bridge_tournament.core.exception.TournamentParticipationException;
import thor.bridge_tournament.core.exception.TournamentStateException;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
import thor.bridge_tournament.core.mapping.BoardMapper;
import thor.bridge_tournament.core.mapping.MovementMapper;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.mapping.UserMapper;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.dto.movement.MovementDto;
import thor.bridge_tournament.core.port.dto.tournament.PairDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentPlayers;
import thor.bridge_tournament.core.port.dto.tournament.TournamentTeamDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentEntryContextDto;
import thor.bridge_tournament.core.port.dto.tournament.CurrentTournamentsDto;
import thor.bridge_tournament.core.port.dto.tournament.TournamentSummaryDto;
import thor.bridge_tournament.core.port.dto.board.BoardEntryDto;
import thor.bridge_tournament.core.port.dto.board.BoardDto;
import thor.bridge_tournament.core.port.input.TournamentService;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard;
import thor.bridge_tournament.core.domain.movement.ScheduledBoard.Placement;
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.domain.TournamentStatusNotifications;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.*;
import thor.bridge_tournament.core.port.output.repository.BoardEntryRepository;
import thor.bridge_tournament.core.port.output.TournamentTarget;
import thor.bridge_tournament.core.port.output.repository.CurrentTournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentRepository;
import thor.bridge_tournament.core.port.output.repository.TournamentTeamRepository.Team;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@AllArgsConstructor
@Slf4j
public class TournamentServiceImpl implements TournamentService {
    private final CurrentTournamentManager currentTournamentManager;
    private final ConfirmationSender confirmationSender;
    private final TransactionalManager transactionalManager;
    private final MovementRepository movementRepository;
    private final BoardRepository boardRepository;
    private final TournamentNodeRepository tournamentGamesRepository;
    private final PairRepository pairRepository;
    private final TournamentStatusNotifications notifications;
    private final BoardEntryManager boardEntryManager;
    private final BoardResultSender sender;
    private final TournamentTeamRepository teams;
    private final ExternalAccountRepository accounts;

    @Override
    public UUID createWebTournament(UUID ownerId, String countType, String name) {
        return createTournament(ownerId, null, countType, name, null, false, false);
    }

    @Override
    public void createTournament(UUID ownerId, Integer boards, String countType, String name, Integer rounds, boolean withMovement) {
        createTournament(ownerId, boards, countType, name, rounds, withMovement, true);
    }

    private UUID createTournament(UUID ownerId, Integer boards, String countType, String name, Integer rounds,
                                  boolean withMovement, boolean alwaysSelect) {
        return transactionalManager.executeTransactional(() -> {
            availablePlayer(ownerId, null);
            Tournament tournament = new Tournament(ownerId, boards, rounds, CountType.fromStandardName(countType), name, withMovement);
            TournamentDto tournamentDto = TournamentMapper.toDto(tournament);
            UUID uuid = currentTournamentManager.getTournamentRepository().save(tournamentDto);
            boolean selectForOwner = alwaysSelect || accounts.hasAccount(ownerId, IdentityProvider.TELEGRAM);
            if (selectForOwner) currentTournamentManager.updateBindings(bindings -> bindings.switchTd(uuid, ownerId));
            if (withMovement) {
                getBoards(tournament, uuid);
            }
            transactionalManager.afterCommit(() -> log.info("tournament_created tournament_id={} actor_id={} status={} select_for_owner={}",
                    uuid, ownerId, tournament.getStatus(), selectForOwner));
            return uuid;
        });
    }

    @Override
    public void addTournamentDirector(UUID ownerId, UUID tdId) {
        addTournamentDirector(ownerId, tdId, false, null);
    }

    @Override
    public void inviteTournamentDirector(UUID ownerId, UUID tdId, UUID expectedTournamentId) {
        addTournamentDirector(ownerId, tdId, true, expectedTournamentId);
    }

    private void addTournamentDirector(UUID ownerId, UUID tdId, boolean invite, UUID expectedTournamentId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockDirectorTournament(ownerId, expectedTournamentId);
            availablePlayer(tdId, tournament.getUuid());
            if (tournament.getTds().contains(tdId)) {
                tournament.checkParticipantsCanBeChanged();
            } else {
                tournament.addTd(tdId);
                currentTournamentManager.getTournamentRepository().save(TournamentMapper.toDto(tournament));
            }
            if (invite) {
                confirmationSender.inviteDirector(new ConfirmationSender.DirectorInvitation(tournament.getUuid(), tournament.getName(), tdId));
            } else {
                currentTournamentManager.updateBindings(bindings -> bindings.switchTd(tournament.getUuid(), tdId));
            }
            transactionalManager.afterCommit(() -> log.info(
                    "tournament_director_added tournament_id={} actor_id={} director_id={} invite={}",
                    tournament.getUuid(), ownerId, tdId, invite));
        });
    }

    @Override
    public void addPlayer(UUID ownerId, UUID playerId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(ownerId));
            if (!tournament.getTds().contains(ownerId)) {
                throw new TournamentAccessException(tournament.getUuid(), TournamentAccessException.Reason.DIRECTOR_REQUIRED);
            }
            tournament.checkParticipantsCanBeChanged();
            addPlayer(tournament, playerId);
        });
    }

    @Override
    public PairRegistrationResult addPair(UUID ownerId, UUID initiatorId, UUID partnerId) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(ownerId));
            if (!tournament.getTds().contains(ownerId)) {
                throw new TournamentAccessException(tournament.getUuid(), TournamentAccessException.Reason.DIRECTOR_REQUIRED);
            }
            tournament.checkParticipantsCanBeChanged();
            return addPair(tournament, initiatorId, partnerId, ownerId);
        });
    }

    @Override
    public PairRegistrationResult addPairWithRegistration(UUID directorId, UUID tournamentId, UserDto first, UserDto second) {
        log.info("director_pair_registration_requested tournament_id={} actor_id={} first_player_id={} second_player_id={} register_first={} register_second={}",
                tournamentId, directorId, first.id(), second.id(), first.id() == null, second.id() == null);
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(directorId));
            if (!tournament.getUuid().equals(tournamentId)) {
                throw new TournamentSelectionChangedException(tournamentId, tournament.getUuid());
            }
            tournament.checkDirector(directorId);
            tournament.checkParticipantsCanBeChanged();
            UUID firstId = first.id() == null ? registerTournamentPlayer(tournamentId, first) : first.id();
            UUID secondId = second.id() == null ? registerTournamentPlayer(tournamentId, second) : second.id();
            PairRegistrationResult result = addPair(tournament, firstId, secondId, directorId);
            if (result.alreadyRegistered()) return result;
            transactionalManager.afterCommit(() -> log.info(
                    "director_pair_registered tournament_id={} actor_id={} pair_id={} first_player_id={} second_player_id={} registered_first={} registered_second={}",
                    tournamentId, directorId, result.pairId(), firstId, secondId, first.id() == null, second.id() == null));
            return result;
        });
    }

    @Override
    public List<TournamentSummaryDto> getRecentTournaments() {
        Instant now = Instant.now();
        return currentTournamentManager.getTournamentRepository().findCreatedBetween(now.minus(1, ChronoUnit.HOURS), now);
    }

    @Override
    public TournamentPlayers getRegistrationPlayers(UUID tournamentId) {
        Tournament tournament = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getById(tournamentId));
        tournament.checkPlayersCanBeAdded();
        return getPlayers(tournamentId);
    }

    @Override
    public void joinTournament(UUID tournamentId, UUID playerId, UUID partnerId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(tournamentId));
            tournament.checkPlayersCanBeAdded();
            if (partnerId != null) {
                addPair(tournament, playerId, partnerId, null);
            } else {
                addPlayer(tournament, playerId);
            }
        });
    }

    @Override
    public boolean restorePlayerBinding(UUID tournamentId, UUID playerId) {
        return transactionalManager.executeTransactional(() -> {
            TournamentRepository repository = currentTournamentManager.getTournamentRepository();
            Tournament tournament = TournamentMapper.fromDto(repository.getByIdForUpdate(tournamentId));
            tournament.checkPlayersCanBeAdded();
            if (!repository.getAllPlayerIds(tournamentId).contains(playerId)) {
                throw new TournamentParticipationException(tournamentId, TournamentParticipationException.Reason.PLAYER_NOT_PARTICIPATING);
            }
            CurrentTournamentRepository current = currentTournamentManager.getCurrentTournamentRepository();
            if (current.getTournamentIdByPlayer(playerId).filter(tournamentId::equals).isPresent()) return false;
            current.switchPlayer(tournamentId, playerId);
            return true;
        });
    }

    @Override
    public UUID registerPartnerAndJoin(UUID tournamentId, UUID playerId, UserDto partner) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(tournamentId));
            tournament.checkPlayersCanBeAdded();
            UUID partnerId = registerTournamentPlayer(tournamentId, partner);
            addPair(tournament, playerId, partnerId, null);
            return partnerId;
        });
    }

    private UUID registerTournamentPlayer(UUID tournamentId, UserDto profile) {
        User user = new User(null, profile.name(), profile.surname(), new SportCategory(profile.sportCategory()),
                null, false, tournamentId);
        return currentTournamentManager.getUserRepository().addUser(UserMapper.toDto(user));
    }

    private void addPlayer(Tournament tournament, UUID playerId) {
        UserDto player = availablePlayer(playerId, tournament.getUuid());
        TournamentRepository repository = currentTournamentManager.getTournamentRepository();
        if (repository.getAllPlayerIds(tournament.getUuid()).contains(playerId)) {
            throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.ALREADY_REGISTERED);
        }
        List<UUID> waiting = repository.getPlayersWithoutPair(tournament.getUuid());
        if (waiting.isEmpty()) {
            repository.addPlayerWithoutPair(playerId, tournament.getUuid());
            currentTournamentManager.updateBindings(bindings -> bindings.switchPlayer(tournament.getUuid(), playerId));
            return;
        }
        UserDto first = currentTournamentManager.getUserRepository().getById(waiting.getFirst());
        UserDto second = player;
        addPairToTournament(tournament.getUuid(), first, second);
        notifyPartnerFound(tournament, first, second);
        notifyPartnerFound(tournament, second, first);
    }

    private void notifyPartnerFound(Tournament tournament, UserDto player, UserDto partner) {
        String message = "В турнире «" + tournament.getName() + "» найден партнёр: "
                + partner.surname() + " " + partner.name() + ".";
        transactionalManager.afterCommit(() -> {
            try {
                sender.sendMessage(player.id(), message);
            } catch (RuntimeException error) {
                log.warn("Не удалось сообщить игроку {} о найденном партнёре", player.id(), error);
            }
        });
    }

    private Tournament lockTournament(Tournament tournament) {
        return TournamentMapper.fromDto(currentTournamentManager.getTournamentRepository().getByIdForUpdate(tournament.getUuid()));
    }

    private PairRegistrationResult addPair(Tournament tournament, UUID initiatorId, UUID partnerId, UUID directorId) {
        if (initiatorId.equals(partnerId)) {
            throw new DomainValidationException("В паре должны быть два разных игрока");
        }
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        for (PairDto pair : pairs) {
            if (!pair.hasPlayer(initiatorId) && !pair.hasPlayer(partnerId)) continue;
            if (directorId == null || !pair.matches(initiatorId, partnerId)) {
                throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PLAYER_ALREADY_PAIRED);
            }
            int restored = selectTelegramPlayers(tournament.getUuid(), pair.id(), pair.firstPlayer(), pair.secondPlayer());
            transactionalManager.afterCommit(() -> log.info(
                    "director_pair_binding_restored tournament_id={} actor_id={} pair_id={} first_player_id={} second_player_id={} linked={}",
                    tournament.getUuid(), directorId, pair.id(), initiatorId, partnerId, restored));
            return new PairRegistrationResult(pair.id(), true, restored);
        }
        UUID id = addPairToTournament(tournament.getUuid(), availablePlayer(initiatorId, tournament.getUuid()),
                availablePlayer(partnerId, tournament.getUuid()));
        return new PairRegistrationResult(id, false, 0);
    }

    private UserDto availablePlayer(UUID playerId, UUID tournamentId) {
        UserDto player = currentTournamentManager.getUserRepository().getById(playerId);
        UserMapper.fromDto(player).checkAvailableForTournament(tournamentId);
        return player;
    }

    @Override
    public List<UserDto> removePlayer(UUID tdId, UUID playerId) {
        return removePlayer(tdId, playerId, null);
    }

    @Override
    public PlayerRemoval previewPlayerRemoval(UUID tdId, UUID playerId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        tournament.checkDirector(tdId);
        tournament.checkParticipantsCanBeChanged();
        Optional<PairDto> pair = participantPair(tournament.getUuid(), playerId);
        pair.ifPresent(value -> checkPairRemovalAllowed(tournament, value));
        return describeRemoval(tournament, playerId, pair.orElse(null));
    }

    @Override
    public List<UserDto> removePlayer(UUID tdId, PlayerRemoval removal) {
        return removePlayer(tdId, removal.playerId(), removal);
    }

    private List<UserDto> removePlayer(UUID tdId, UUID playerId, PlayerRemoval expected) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(tdId));
            if (!tournament.getTds().contains(tdId)) {
                throw new TournamentAccessException(tournament.getUuid(), TournamentAccessException.Reason.DIRECTOR_REQUIRED);
            }
            tournament.checkParticipantsCanBeChanged();
            if (expected != null && !expected.tournamentId().equals(tournament.getUuid())) {
                throw new TournamentSelectionChangedException(expected.tournamentId(), tournament.getUuid());
            }
            return removePlayer(tournament, playerId, expected);
        });
    }

    @Override
    public List<UserDto> leaveTournament(UUID playerId) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByPlayerId(playerId));
            tournament.checkPlayerCanLeave();
            List<UserDto> removed = removePlayer(tournament, playerId, null);
            List<UUID> removedIds = removed.stream().map(UserDto::id).toList();
            BoardEntryRepository entries = boardEntryManager.getBoardEntryRepository();
            for (BoardEntryDto draft : entries.findDraftsForPlayers(tournament.getUuid(), removedIds)) {
                if (removedIds.stream().anyMatch(id -> boardEntryManager.getWorkflow().isOpponent(draft, id))) {
                    entries.softDelete(draft.id());
                }
            }
            transactionalManager.afterCommit(() -> log.info("tournament_players_left tournament_id={} actor_id={} player_ids={}",
                    tournament.getUuid(), playerId, removedIds));
            return removed;
        });
    }

    @Override
    public boolean detachPlayer(UUID playerId, UUID tournamentId) {
        return currentTournamentManager.getCurrentTournamentRepository().clearPlayer(tournamentId, playerId);
    }

    @Override
    public boolean detachDirector(UUID directorId, UUID tournamentId) {
        return currentTournamentManager.getCurrentTournamentRepository().clearTd(tournamentId, directorId);
    }

    private Optional<PairDto> participantPair(UUID tournamentId, UUID playerId) {
        return pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournamentId)).stream()
                .filter(candidate -> candidate.hasPlayer(playerId)).findFirst();
    }

    private PlayerRemoval describeRemoval(Tournament tournament, UUID playerId, PairDto pair) {
        UUID tournamentId = tournament.getUuid();
        Set<Placement> unplayed = pair == null || !tournament.hasSchedule() ? Set.of()
                : tournamentGamesRepository.getSchedule(tournamentId).stream()
                .filter(row -> row.entryId() == null && row.placement().round() > 0 && row.placement().hasPair(pair.id()))
                .map(ScheduledBoard::placement).collect(Collectors.toUnmodifiableSet());
        return new PlayerRemoval(tournamentId, playerId, pair, unplayed);
    }

    private List<UserDto> removePlayer(Tournament tournament, UUID playerId, PlayerRemoval expected) {
        TournamentRepository repository = currentTournamentManager.getTournamentRepository();
        Optional<PairDto> pair = participantPair(tournament.getUuid(), playerId);
        if (expected != null && !expected.equals(describeRemoval(tournament, playerId, pair.orElse(null)))) {
            throw new DomainConflictException("Состав пары или её расписание изменились. Выберите участника заново.");
        }
        List<UUID> removedIds;
        if (pair.isPresent()) {
            PairDto selected = pair.get();
            checkPairRemovalAllowed(tournament, selected);
            removedIds = List.of(selected.firstPlayer().id(), selected.secondPlayer().id()).stream().distinct().toList();
            repository.removePair(selected.id(), tournament.getUuid());
            if (tournament.hasSchedule()) tournamentGamesRepository.removeUnplayedBoardsForPair(tournament.getUuid(), selected.id());
        } else {
            if (!repository.getPlayersWithoutPair(tournament.getUuid()).contains(playerId)) {
                throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PLAYER_NOT_PARTICIPATING);
            }
            removedIds = List.of(playerId);
        }
        repository.removePlayersWithoutPair(tournament.getUuid(), removedIds);
        currentTournamentManager.updateBindings(bindings -> bindings.clearPlayers(tournament.getUuid(), removedIds));
        return currentTournamentManager.getUserRepository().filterByIds(removedIds);
    }

    private void checkPairRemovalAllowed(Tournament tournament, PairDto pair) {
        if (tournament.isTeamMovement() && teams.findByTournamentId(tournament.getUuid()).stream()
                .anyMatch(team -> team.contains(pair.id()))) {
            throw new DomainValidationException("Пара участвует в командном движении. Для замены игрока откройте «Участники и судьи» в /tournament и выберите «Заменить игрока».");
        }
    }

    @Override
    public void changePlayer(UUID tdId, UUID playerId, UUID replacementId) {
        transactionalManager.executeTransactional(() -> {
            TournamentRepository repository = currentTournamentManager.getTournamentRepository();
            Tournament tournament = TournamentMapper.fromDto(repository.getByIdForUpdate(currentTournamentManager.getByTd(tdId).getUuid()));
            tournament.checkDirector(tdId);
            String operationId = MDC.get(OperationLogContext.ID);
            log.info("tournament_player_replacement_requested operation_id={} tournament_id={} actor_id={} player_id={} replacement_id={} status={}",
                    operationId, tournament.getUuid(), tdId, playerId, replacementId, tournament.getStatus());
            tournament.checkPlayerCanBeReplaced();
            if (playerId.equals(replacementId)) {
                throw new DomainValidationException("Нельзя заменить игрока самим собой");
            }
            List<UUID> participants = repository.getAllPlayerIds(tournament.getUuid());
            if (!participants.contains(playerId)) {
                throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PLAYER_NOT_PARTICIPATING);
            }
            if (participants.contains(replacementId)) {
                throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.REPLACEMENT_ALREADY_PARTICIPATING);
            }
            List<UserDto> replacements = currentTournamentManager.getUserRepository().filterByIds(List.of(replacementId));
            if (replacements.isEmpty()) {
                throw new ResourceNotFoundException("Новый игрок не найден. Сначала ему нужно зарегистрироваться.");
            }
            UserMapper.fromDto(replacements.getFirst()).checkAvailableForTournament(tournament.getUuid());
            repository.changePlayer(tournament.getUuid(), playerId, replacementId);
            currentTournamentManager.updateBindings(bindings -> {
                bindings.clearPlayers(tournament.getUuid(), List.of(playerId));
                bindings.switchPlayer(tournament.getUuid(), replacementId);
            });
            boardEntryManager.getWorkflow().afterPlayerReplaced(replacementId,
                    boardEntryManager.getBoardEntryRepository().findDraftsForPlayer(tournament.getUuid(), replacementId),
                    tournament.getCountType());
            transactionalManager.afterCommit(() -> log.info(
                    "tournament_player_changed tournament_id={} actor_id={} player_id={} replacement_id={} operation_id={}",
                    tournament.getUuid(), tdId, playerId, replacementId, operationId));
        });
    }

    @Override
    public List<UserDto> getTds(UUID tdId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        return currentTournamentManager.getUserRepository().filterByIds(tournament.getTds());
    }

    @Override
    public TournamentPlayers getAllPlayers(UUID tdId) {
        Tournament tournament = currentTournamentManager.getByTd(tdId);
        return getRoster(tournament.getUuid());
    }

    private TournamentPlayers getRoster(UUID tournamentId) {
        TournamentPlayers players = getPlayers(tournamentId);
        List<Team> registered = teams.findByTournamentId(tournamentId);
        if (registered.isEmpty()) {
            return players;
        }
        Map<UUID, PairDto> pairsById = players.pairs().stream().collect(Collectors.toMap(PairDto::id, pair -> pair));
        List<TournamentTeamDto> roster = registered.stream().map(team -> new TournamentTeamDto(
                team.id(), team.name(), pairsById.get(team.firstPairId()), pairsById.get(team.secondPairId()))).toList();
        return new TournamentPlayers(players.playersWithOutPair(), players.pairs(), tournamentId, roster);
    }

    @Override
    public TournamentPlayers getAllPlayers(UUID tdId, UUID tournamentId) {
        return transactionalManager.executeTransactional(() -> {
            Tournament tournament = currentTournamentManager.getSelected(tdId, tournamentId, false);
            tournament.checkDirector(tdId);
            return getPlayers(tournamentId);
        });
    }

    private TournamentPlayers getPlayers(UUID tournamentId) {
        List<UserDto> playersWithoutPairs = currentTournamentManager.getUserRepository().filterByIds(currentTournamentManager.getTournamentRepository().getPlayersWithoutPair(tournamentId));
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournamentId));
        return new TournamentPlayers(playersWithoutPairs, pairs, tournamentId);
    }

    @Override
    public CurrentTournamentsDto getCurrentTournaments(UUID userId) {
        return transactionalManager.executeTransactional(() -> {
            TournamentTarget current = currentTournamentManager.target();
            var cache = new HashMap<UUID, CurrentTournamentsDto.TournamentDetails>();
            CurrentTournamentsDto.TournamentDetails player = current.getTournamentIdByPlayer(userId).map(id -> currentDetails(id, cache)).orElse(null);
            CurrentTournamentsDto.TournamentDetails director = current.getTournamentIdByTd(userId).map(id -> currentDetails(id, cache)).orElse(null);
            if (player != null && player.players().playersWithOutPair().stream().noneMatch(user -> user.id().equals(userId))
                    && player.players().pairs().stream().noneMatch(pair -> pair.firstPlayer().id().equals(userId)
                    || pair.secondPlayer().id().equals(userId))) {
                player = null;
            }
            if (director != null && !director.tournament().tds().contains(userId)) {
                director = null;
            }
            return new CurrentTournamentsDto(player, director);
        });
    }

    private CurrentTournamentsDto.TournamentDetails currentDetails(UUID tournamentId,
            Map<UUID, CurrentTournamentsDto.TournamentDetails> cache) {
        try {
            return cache.computeIfAbsent(tournamentId, id -> new CurrentTournamentsDto.TournamentDetails(
                    currentTournamentManager.getTournamentRepository().getById(id), getRoster(id)));
        } catch (ResourceNotFoundException _) {
            return null;
        }
    }

    @Override
    public TournamentEntryContextDto getBoardEntryContext(UUID playerId) {
        return getBoardEntryContext(playerId, false);
    }

    @Override
    public TournamentEntryContextDto getOutsideMovementEntryContext(UUID playerId) {
        return getBoardEntryContext(playerId, true);
    }

    private TournamentEntryContextDto getBoardEntryContext(UUID playerId, boolean outsideMovement) {
        Tournament tournament = currentTournamentManager.getByPlayerId(playerId);
        tournament.checkEntryAllowed();
        Set<UUID> scheduled = !outsideMovement
                ? tournamentGamesRepository.findScheduledPlayerIds(tournament.getUuid()) : Set.of();
        if (scheduled.contains(playerId)) {
            return new TournamentEntryContextDto(true, List.of());
        }
        List<PairDto> pairs = pairRepository.filterByIds(currentTournamentManager.getTournamentRepository().getAllPairs(tournament.getUuid()));
        PairDto ownPair = pairs.stream().filter(pair -> pair.firstPlayer().id().equals(playerId)
                || pair.secondPlayer().id().equals(playerId)).findFirst()
                .orElseThrow(() -> new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.PAIR_REQUIRED));
        return new TournamentEntryContextDto(false, pairs.stream().filter(pair -> !pair.id().equals(ownPair.id()))
                .flatMap(pair -> java.util.stream.Stream.of(pair.firstPlayer(), pair.secondPlayer())).toList());
    }

    @Override
    public void startTournament(UUID ownerId) {
        startTournament(ownerId, null, true);
    }

    @Override
    public TournamentPlayers getStartOptions(UUID directorId) {
        Tournament tournament = currentTournamentManager.getByTd(directorId);
        tournament.checkDirector(directorId);
        return getPlayers(tournament.getUuid());
    }

    @Override
    public void startTournament(UUID directorId, UUID tournamentId) {
        startTournament(directorId, tournamentId, false);
    }

    private void startTournament(UUID directorId, UUID tournamentId, boolean useLegacySetup) {
        transactionalManager.executeTransactional(() -> {
            TournamentRepository repository = currentTournamentManager.getTournamentRepository();
            Tournament tournament = lockDirectorTournament(directorId, tournamentId);
            TournamentStatus previousStatus = tournament.getStatus();
            tournament.start();
            if (!useLegacySetup || tournament.getBoards() == null || tournament.hasSchedule()) {
                saveStatus(tournament, directorId, previousStatus);
                return;
            }
            List<UUID> playersWithOutPair = repository.getPlayersWithoutPair(tournament.getUuid());
            currentTournamentManager.updateBindings(bindings -> bindings.clearPlayers(tournament.getUuid(), playersWithOutPair));
            for (UUID excludedPlayer : playersWithOutPair) {
                transactionalManager.afterCommit(() -> confirmationSender.oddNumberOfPlayers(excludedPlayer, tournament.getName()));
            }
            repository.removePlayersWithOutPairs(tournament.getUuid());

            List<PairDto> pairs = pairRepository.filterByIds(repository.getAllPairs(tournament.getUuid()));
            if (pairs.size() < 2) {
                throw new TournamentParticipationException(tournament.getUuid(), TournamentParticipationException.Reason.NOT_ENOUGH_PAIRS);
            }
            int pairsCount = pairs.size() % 2 == 0 ? pairs.size() : pairs.size() + 1;
            Optional<MovementDto> movementDto = movementRepository.find(MovementType.HOWELL, pairsCount, tournament.getPossibleRoundsQuantity());
            if (movementDto.isEmpty()) {
                throw new MovementNotFoundException(pairsCount);
            }
            Movement movement = MovementMapper.fromDto(movementDto.get());
            List<TournamentNode> tournamentNodes = movement.scheduleTournament(
                    new AverageBoardSelector(getBoards(tournament, tournament.getUuid()), movement.getRoundsCount()),
                    pairs,
                    tournament.getUuid()
            );
            tournamentGamesRepository.addNodes(tournamentNodes);
            saveStatus(tournament, directorId, previousStatus);
            for (PairDto pair : pairs) {
                activatePair(tournament.getUuid(), pair.firstPlayer(), pair.secondPlayer());
            }
        });
    }

    @Override
    public void cancelTournamentStart(UUID directorId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockDirectorTournament(directorId, null);
            TournamentStatus previousStatus = tournament.getStatus();
            tournament.cancelStart();
            UUID tournamentId = tournament.getUuid();
            if (tournamentGamesRepository.hasActiveEntries(tournamentId)) {
                throw new DomainValidationException("Старт нельзя отменить, пока в турнире есть результаты или черновики.");
            }
            tournamentGamesRepository.deleteSchedule(tournamentId);
            saveStatus(tournament, directorId, previousStatus);
        });
    }

    private Tournament lockDirectorTournament(UUID directorId, UUID expectedId) {
        Tournament tournament = lockTournament(currentTournamentManager.getByTd(directorId));
        if (expectedId != null && !expectedId.equals(tournament.getUuid())) {
            throw new TournamentSelectionChangedException(expectedId, tournament.getUuid());
        }
        tournament.checkDirector(directorId);
        return tournament;
    }

    private List<Integer> getBoards(Tournament tournament, UUID tournamentId) {
        List<Board> alreadyAdded = boardRepository.getBoardsForTournament(tournamentId).stream()
                .map(BoardMapper::fromDto)
                .toList();
        List<Board> added = tournament.generateBoards(alreadyAdded.stream()
                .map(Board::getNumber)
                .collect(Collectors.toSet()));
        transactionalManager.executeTransactional(() -> {
            for (Board board: added) {
                int boardId = boardRepository.save(BoardMapper.toDto(board));
                boardRepository.addBoardToTournament(boardId, tournamentId);
            }
        });
        List<Board> allBoards = new ArrayList<>(alreadyAdded);
        allBoards.addAll(added);
        return allBoards.stream().map(Board::getNumber).sorted().toList();
    }

    @Override
    public void addBoardToTournament(int boardId, UUID tdId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = lockTournament(currentTournamentManager.getByTd(tdId));
            tournament.checkDirector(tdId);
            UUID id = tournament.getUuid();
            BoardDto board = boardRepository.getById(boardId)
                    .orElseThrow(() -> new ResourceNotFoundException("Сдача с ID " + boardId + " не найдена."));
            if (boardRepository.findIdByTournament(id, board.number()).isPresent()) {
                log.info("tournament_board_duplicate actor_id={} tournament_id={} board_id={} number={}",
                        tdId, id, boardId, board.number());
                throw new DomainConflictException("Сдача № " + board.number() + " уже есть в турнире.");
            }
            boardRepository.addBoardToTournament(boardId, id);
            transactionalManager.afterCommit(() -> log.info("tournament_board_added actor_id={} tournament_id={} board_id={} number={}",
                    tdId, id, boardId, board.number()));
        });
    }

    @Override
    public void setPreliminaryResultsStatus(UUID tdId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = currentTournamentManager.getByTd(tdId);
            tournament.checkDirector(tdId);
            TournamentStatus previousStatus = tournament.getStatus();
            tournament.setPreliminaryResultsStatus();
            saveStatus(tournament, tdId, previousStatus);
        });
    }

    @Override
    public void finishTournament(UUID tdId) {
        transactionalManager.executeTransactional(() -> {
            Tournament tournament = currentTournamentManager.getByTd(tdId);
            tournament.checkDirector(tdId);
            TournamentStatus previousStatus = tournament.getStatus();
            tournament.finish();
            saveStatus(tournament, tdId, previousStatus);
        });
    }

    private void saveStatus(Tournament tournament, UUID actorId, TournamentStatus previousStatus) {
        TournamentRepository repository = currentTournamentManager.getTournamentRepository();
        Tournament stored = TournamentMapper.fromDto(repository.getByIdForUpdate(tournament.getUuid()));
        stored.checkDirector(actorId);
        if (stored.getStatus() != previousStatus) {
            throw new TournamentStateException(tournament.getUuid(), stored.getStatus(), TournamentStateException.Operation.CONFIRM_STATUS_CHANGE);
        }
        repository.save(TournamentMapper.toDto(tournament));
        transactionalManager.afterCommit(() -> log.info("tournament_status_changed tournament_id={} actor_id={} from={} to={}",
                tournament.getUuid(), actorId, previousStatus, tournament.getStatus()));
        notifications.statusChanged(tournament, repository.getAllPlayerIds(tournament.getUuid()));
    }

    private UUID addPairToTournament(UUID tournamentId, UserDto firstPlayer, UserDto secondPlayer) {
        PairDto pair = new PairDto(null, firstPlayer, secondPlayer);
        UUID pairId = pairRepository.addPair(pair);
        currentTournamentManager.getTournamentRepository().addPair(pairId, tournamentId);
        currentTournamentManager.getTournamentRepository().removePlayersWithoutPair(
                tournamentId, List.of(firstPlayer.id(), secondPlayer.id()));
        if (currentTournamentManager.selectLinkedPlayersOnRegistration()) {
            selectTelegramPlayers(tournamentId, pairId, firstPlayer, secondPlayer);
        } else {
            activatePair(tournamentId, firstPlayer, secondPlayer);
        }
        return pairId;
    }

    private int selectTelegramPlayers(UUID tournamentId, UUID pairId, UserDto firstPlayer, UserDto secondPlayer) {
        List<UUID> linked = List.of(firstPlayer, secondPlayer).stream()
                .filter(UserDto::externallyAvailable)
                .map(UserDto::id).sorted()
                .filter(playerId -> accounts.hasAccount(playerId, IdentityProvider.TELEGRAM)).toList();
        CurrentTournamentRepository bindings = currentTournamentManager.getCurrentTournamentRepository();
        linked.forEach(playerId -> bindings.switchPlayer(tournamentId, playerId));
        transactionalManager.afterCommit(() -> log.info(
                "pair_telegram_players_selected tournament_id={} pair_id={} player_ids={}", tournamentId, pairId, linked));
        return linked.size();
    }

    private void activatePair(UUID tournamentId, UserDto firstPlayer, UserDto secondPlayer) {
        currentTournamentManager.updateBindings(bindings -> List.of(firstPlayer, secondPlayer).stream()
                .map(UserDto::id).sorted().forEach(playerId -> bindings.switchPlayer(tournamentId, playerId)));
    }
}
