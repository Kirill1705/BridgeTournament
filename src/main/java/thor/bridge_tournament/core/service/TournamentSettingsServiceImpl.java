package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.DomainValidationException;
import thor.bridge_tournament.core.exception.TournamentNotFoundException;
import thor.bridge_tournament.core.mapping.TournamentMapper;
import thor.bridge_tournament.core.port.dto.UserSettingDto;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.core.port.input.TournamentSettingsService;
import thor.bridge_tournament.core.port.output.TransactionalManager;
import thor.bridge_tournament.core.port.output.repository.TournamentSettingsRepository;

import java.util.List;
import java.util.UUID;

@RequiredArgsConstructor
public class TournamentSettingsServiceImpl implements TournamentSettingsService {
    private final UserSettingsRegistry registry = new UserSettingsRegistry(List.of(
            TournamentSettings.IMP_TRIM, TournamentSettings.TEAMS_ENABLED));
    private final CurrentTournamentManager current;
    private final TournamentSettingsRepository repository;
    private final TransactionalManager transactions;

    @Override
    public SettingsEditor editSettings(UUID directorId) {
        Tournament tournament = currentDirectorTournament(directorId);
        tournament.checkDirector(directorId);
        UUID tournamentId = tournament.getUuid();
        return new SettingsEditor(registry.getSettings(),
                key -> {
                    Tournament selected = currentDirectorTournament(directorId);
                    checkSelection(selected.getUuid(), tournamentId);
                    selected.checkDirector(directorId);
                    return getValue(tournamentId, registry.get(SettingKey.fromString(key)));
                },
                (key, input) -> transactions.executeTransactional(() -> {
                    Tournament locked = TournamentMapper.fromDto(current.getTournamentRepository().getByIdForUpdate(tournamentId));
                    locked.checkDirector(directorId);
                    UUID selectedId = current.getCurrentTournamentRepository().getTournamentIdByTd(directorId).orElse(null);
                    checkSelection(selectedId, tournamentId);
                    saveValue(tournamentId, registry.get(SettingKey.fromString(key)), input);
                }));
    }

    private Tournament currentDirectorTournament(UUID directorId) {
        try {
            return current.getByTd(directorId);
        } catch (TournamentNotFoundException e) {
            throw new DomainValidationException("У вас нет текущего турнира, в котором вы судья.");
        }
    }

    private void checkSelection(UUID selected, UUID expected) {
        if (!expected.equals(selected)) {
            throw new DomainValidationException("Текущий судейский турнир изменился. Вызовите команду настроек заново.");
        }
    }

    private <T> UserSettingDto<T> getValue(UUID tournamentId, UserSetting<T> setting) {
        return new UserSettingDto<>(setting, repository.find(tournamentId, setting).orElseGet(setting::defaultValue));
    }

    private <T> void saveValue(UUID tournamentId, UserSetting<T> setting, String input) {
        repository.save(tournamentId, setting, setting.parseInput(input));
    }
}
