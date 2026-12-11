package thor.bridge_tournament.core.service;

import lombok.RequiredArgsConstructor;
import thor.bridge_tournament.core.domain.CurrentTournamentManager;
import thor.bridge_tournament.core.domain.settings.SettingKey;
import thor.bridge_tournament.core.domain.settings.TournamentSettings;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.domain.settings.UserSettingsRegistry;
import thor.bridge_tournament.core.domain.tournament.Tournament;
import thor.bridge_tournament.core.exception.TournamentSelectionChangedException;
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
        Tournament tournament = current.getByTd(directorId);
        tournament.checkDirector(directorId);
        UUID tournamentId = tournament.getUuid();
        return new SettingsEditor(registry.getSettings(),
                key -> {
                    Tournament selected = current.getByTd(directorId);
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

    @Override
    public List<UserSettingDto<?>> readSettings(UUID userId, UUID tournamentId) {
        current.getSelected(userId, tournamentId, false);
        return registry.getSettings().stream().<UserSettingDto<?>>map(setting -> getValue(tournamentId, setting)).toList();
    }

    private void checkSelection(UUID selected, UUID expected) {
        if (!expected.equals(selected)) {
            throw new TournamentSelectionChangedException(expected, selected);
        }
    }

    private <T> UserSettingDto<T> getValue(UUID tournamentId, UserSetting<T> setting) {
        return new UserSettingDto<>(setting, repository.find(tournamentId, setting).orElseGet(setting::defaultValue));
    }

    private <T> void saveValue(UUID tournamentId, UserSetting<T> setting, String input) {
        repository.save(tournamentId, setting, setting.parseInput(input));
    }
}
