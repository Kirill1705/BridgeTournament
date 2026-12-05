package thor.bridge_tournament.core.domain.settings;

public final class TournamentSettings {
    public static final PercentageSetting IMP_TRIM = new PercentageSetting(
            SettingKey.IMP_TRIM_FRACTION, "Отсечение с каждого края для IMP", 0.1, 0, 0.5);
    public static final BooleanUserSetting TEAMS_ENABLED = new BooleanUserSetting(
            SettingKey.TEAMS_ENABLED, "Поддержка команд", false);

    private TournamentSettings() {}
}
