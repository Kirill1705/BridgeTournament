package thor.bridge_tournament.infrastructure;

import org.springframework.context.ApplicationEventPublisher;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import thor.bridge_tournament.core.domain.BoardEntryManager;
import thor.bridge_tournament.core.domain.BoardAccess;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.BoardEntryWorkflow;
import thor.bridge_tournament.core.domain.TournamentScoring;
import thor.bridge_tournament.core.domain.TournamentStatusNotifications;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import org.springframework.context.annotation.Lazy;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.port.input.*;
import thor.bridge_tournament.core.port.output.ConfirmationSender;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.PbnReader;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;
import thor.bridge_tournament.core.port.output.repository.*;
import thor.bridge_tournament.core.service.*;

import java.util.List;

@Configuration
public class ServiceConfig {
    @Bean
    public TournamentStatusNotifications tournamentStatusNotifications(UserSettingsRepository settings,
            UserSettingsRegistry registry, @Lazy BoardResultSender sender, TransactionalManager transactions) {
        return new TournamentStatusNotifications(settings, registry, sender, transactions);
    }

    @Bean
    public BoardEntryEditService boardEntryEditService(BoardEntryManager manager, TransactionalManager transactions) {
        return new BoardEntryEditServiceImpl(manager, transactions);
    }

    @Bean
    public TournamentEntryOptionsService tournamentEntryOptionsService(CurrentTournamentManager current,
            PairRepository pairs, TournamentNodeRepository nodes, TransactionalManager transactions) {
        return new TournamentEntryOptionsServiceImpl(current, pairs, nodes, transactions);
    }

    @Bean
    public BoardEntryWorkflow boardEntryWorkflow(UserSettingsRepository settings,
                                                UserSettingsRegistry registry, @Lazy BoardResultSender sender,
                                                TransactionalManager transactions, TournamentTeamService teams,
                                                BoardAnalysisCalculator analysis) {
        return new BoardEntryWorkflow(settings, registry, sender, transactions, teams, analysis);
    }

    @Bean
    public BoardEntryConfirmationService boardEntryConfirmationService(BoardEntryRepository entries,
            TournamentRepository tournaments, TransactionalManager transactions, BoardEntryWorkflow workflow,
            TournamentScoring scoring) {
        return new BoardEntryConfirmationServiceImpl(entries, tournaments, transactions, workflow, scoring);
    }

    @Bean
    public UserSettingsRegistry userSettingsRegistry() {
        return new UserSettingsRegistry(List.of(
                new BooleanUserSetting(SettingKey.REQUEST_RESULT_CONFIRMATION,
                        "Подтверждение результатов", false),
                new BooleanUserSetting(SettingKey.NOTIFY_OWN_BOARD_RESULTS,
                        "Уведомления о результатах", false),
                new BooleanUserSetting(SettingKey.NOTIFY_TOURNAMENT_STATUS,
                        "Статус турнира", true),
                new BooleanUserSetting(SettingKey.SHOW_OWN_PAIR_POINTS,
                        "IMP/MP для своей оси", false),
                new BooleanUserSetting(SettingKey.SHOW_OPENING_LEADS,
                        "Атаки в протоколе сдачи", false),
                new BooleanUserSetting(SettingKey.ASK_BOARD_LOOKUP_MODE,
                        "Спрашивать ID или номер", false),
                new BooleanUserSetting(SettingKey.CONFIRM_MCP_CHANGES,
                        "Подтверждать изменения агента MCP", false)
        ));
    }

    @Bean
    public UserSettingsService userSettingsService(UserSettingsRegistry registry, UserSettingsRepository repository,
                                                  UserRepository users) {
        return new UserSettingsServiceImpl(registry, repository, users);
    }

    @Bean
    public TournamentSettingsService tournamentSettingsService(CurrentTournamentManager current,
            TournamentSettingsRepository repository, TransactionalManager transactions) {
        return new TournamentSettingsServiceImpl(current, repository, transactions);
    }

    @Bean
    public TournamentScoring tournamentScoring(TournamentSettingsRepository repository) {
        return new TournamentScoring(repository);
    }

    @Bean
    public TournamentTeamService tournamentTeamService(CurrentTournamentManager current, TournamentSettingsRepository settings,
            TournamentTeamRepository teams, PairRepository pairs, BoardEntryRepository entries, TournamentScoring scoring,
            TransactionalManager transactions) {
        return new TournamentTeamServiceImpl(current, settings, teams, pairs, entries, scoring, transactions);
    }

    @Bean
    public CurrentTournamentManager currentTournamentManager(UserRepository userRepository, CurrentTournamentRepository currentTournamentRepository, TournamentRepository tournamentRepository) {
        return new CurrentTournamentManager(userRepository, currentTournamentRepository, tournamentRepository);
    }

    @Bean
    public BoardService boardService(BoardRepository repository, PbnReader reader) {
        return new BoardServiceImpl(repository, reader);
    }

    @Bean
    public BoardAccess boardAccess(CurrentTournamentManager current, BoardRepository boards) {
        return new BoardAccess(current, boards);
    }

    @Bean
    public BoardProtocolService boardProtocolService(CurrentTournamentManager current, BoardRepository boards,
            BoardEntryRepository entries, TournamentNodeRepository nodes, TransactionalManager transactions,
            TournamentScoring scoring, TournamentTeamService teams) {
        return new BoardProtocolServiceImpl(current, boards, entries, nodes, transactions, scoring, teams);
    }

    @Bean
    public BoardMinimaxService boardMinimaxService(BoardAccess access, BoardRepository boards,
            BoardAnalysisCalculator calculations, TransactionalManager transactions) {
        return new BoardMinimaxServiceImpl(access, boards, calculations, transactions);
    }

    @Bean
    public BoardDealService boardDealService(CurrentTournamentManager current, BoardRepository boards, PbnReader reader,
                                           TransactionalManager transactions, BoardAnalysisCalculator calculations, BoardAccess access) {
        return new BoardDealServiceImpl(current, boards, reader, transactions, calculations, access);
    }

    @Bean
    public BoardAnalysisService boardAnalysisService(BoardRepository boards, TournamentRepository tournaments,
            @Lazy BoardResultSender sender, TransactionalManager transactions, ApplicationEventPublisher events) {
        return new BoardAnalysisServiceImpl(boards, tournaments, sender, transactions, events::publishEvent);
    }

    @Bean
    public MovementService movementService(TournamentNodeRepository tournamentNodeRepository, TransactionalManager transactionalManager, CurrentTournamentManager currentTournamentManager, MovementRepository movementRepository,
                                           PairRepository pairRepository, BoardRepository boardRepository, BoardEntryRepository boardEntryRepository,
                                           TournamentTeamRepository teams) {
        return new MovementServiceImpl(
                currentTournamentManager,
                tournamentNodeRepository,
                transactionalManager,
                movementRepository,
                pairRepository,
                boardRepository,
                boardEntryRepository,
                teams
                );
    }

    @Bean
    public TournamentScheduleService tournamentScheduleService(CurrentTournamentManager current, TournamentNodeRepository nodes,
            BoardRepository boards, BoardEntryRepository entries, MovementRepository movements, PairRepository pairs,
            TournamentTeamRepository teams, TransactionalManager transactions) {
        return new TournamentScheduleServiceImpl(current, nodes, boards, entries, movements, pairs, teams, transactions);
    }

    @Bean
    public TournamentResultService tournamentResultService(BoardEntryRepository boardEntryRepository, BoardRepository boardRepository,
            CurrentTournamentManager manager, PairRepository pairRepository, TournamentScoring scoring) {
        return new TournamentResultServiceImpl(
                manager,
                boardEntryRepository,
                boardRepository,
                pairRepository,
                scoring
        );
    }

    @Bean
    public UserIdentityService userIdentityService(ExternalAccountRepository externalAccountRepository, UserRepository userRepository,
            TransactionalManager transactionalManager, UserContextRepository userContextRepository, UserProfileMergeRepository profileMerges) {
        return new UserIdentityServiceImpl(externalAccountRepository, userRepository, transactionalManager, userContextRepository, profileMerges);
    }

    @Bean
    public UserService userService(UserRepository userRepository) {
        return new UserServiceImpl(userRepository);
    }

    @Bean
    public DirectorInvitationService directorInvitationService(DirectorInvitationRepository invitations,
            ExternalAccountRepository accounts, CurrentTournamentRepository bindings, TransactionalManager transactions) {
        return new DirectorInvitationService(invitations, accounts, bindings, transactions);
    }

    @Bean
    public TournamentService tournamentService(PairRepository pairRepository, MovementRepository movementRepository, ConfirmationSender confirmationSender, TournamentNodeRepository tournamentNodeRepository, TransactionalManager transactionalManager, BoardRepository boardRepository, CurrentTournamentManager currentTournamentManager, TournamentStatusNotifications notifications, BoardEntryManager boardEntryManager, @Lazy BoardResultSender sender, TournamentTeamRepository teams, ExternalAccountRepository accounts) {
        return new TournamentServiceImpl(
                currentTournamentManager,
                confirmationSender,
                transactionalManager,
                movementRepository,
                boardRepository,
                tournamentNodeRepository,
                pairRepository,
                notifications,
                boardEntryManager,
                sender,
                teams,
                accounts
        );
    }

    @Bean
    public TournamentBoardEntryService tournamentBoardEntryService(CurrentTournamentManager currentTournamentManager, TournamentNodeRepository tournamentNodeRepository, TransactionalManager transactionalManager, BoardEntryManager boardEntryManager, PairRepository pairRepository) {
        return new TournamentBoardEntryServiceImpl(
                currentTournamentManager,
                tournamentNodeRepository,
                transactionalManager,
                boardEntryManager,
                pairRepository
        );
    }

    @Bean
    public BoardEntryManager boardEntryManager(CurrentTournamentManager currentTournamentManager, BoardEntryRepository boardEntryRepository,
                                               BoardRepository boardRepository, BoardEntryWorkflow workflow, TournamentScoring scoring) {
        return new BoardEntryManager(
                currentTournamentManager,
                boardEntryRepository,
                boardRepository,
                workflow,
                scoring
        );
    }

    @Bean
    public BoardEntryService boardEntryService(BoardEntryManager boardEntryManager, TransactionalManager transactions) {
        return new BoardEntryServiceImpl(boardEntryManager, transactions);
    }
}
