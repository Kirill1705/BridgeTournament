package thor.bridge_tournament.presentation.telegram.session.state.settings;

import org.telegram.telegrambots.meta.api.methods.AnswerCallbackQuery;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardRow;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.settings.BooleanUserSetting;
import thor.bridge_tournament.core.domain.settings.EnumUserSetting;
import thor.bridge_tournament.core.domain.settings.PercentageSetting;
import thor.bridge_tournament.core.domain.settings.UserSetting;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.presentation.telegram.session.SessionWithState;
import thor.bridge_tournament.presentation.telegram.session.state.SessionState;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SettingsState implements SessionState<SettingsData> {
    private enum Step { SELECT, REVIEW, VALUE }

    private final SettingsEditor editor;
    private Step step = Step.SELECT;
    private String token = newToken();

    public SettingsState(SettingsEditor editor) {
        this.editor = editor;
    }

    @Override
    public void sendInfo(TelegramClient client, long chatId, SettingsData data) throws TelegramApiException {
        var rows = new ArrayList<InlineKeyboardRow>();
        String text;
        switch (step) {
            case SELECT -> {
                text = "Выберите настройку. Отмена: /cancel.";
                for (int index = 0; index < data.getSettings().size(); index++) {
                    rows.add(new InlineKeyboardRow(button(data.getSettings().get(index).title(), "select:" + index)));
                }
            }
            case REVIEW -> {
                text = data.getSelected().setting().title() + "\nТекущее значение: "
                        + displayValue(data.getSelected().value());
                rows.add(new InlineKeyboardRow(button("Изменить", "change"), button("Оставить", "keep")));
            }
            case VALUE -> {
                if (data.getSelected().setting() instanceof PercentageSetting percentage) {
                    text = "Новое значение настройки «" + percentage.title() + "».\n" + percentage.inputHint();
                    break;
                }
                text = "Выберите новое значение настройки «" + data.getSelected().setting().title() + "».";
                List<String> values = values(data);
                for (int index = 0; index < values.size(); index++) {
                    String label = data.getSelected().setting() instanceof BooleanUserSetting
                            ? (values.get(index).equals("true") ? "Да" : "Нет") : values.get(index);
                    rows.add(new InlineKeyboardRow(button(label, "value:" + index)));
                }
            }
            default -> throw new IllegalStateException("Unknown settings step");
        }
        SendMessage message = SendMessage.builder().chatId(chatId).text(text).build();
        if (!rows.isEmpty()) message.setReplyMarkup(InlineKeyboardMarkup.builder().keyboard(rows).build());
        client.execute(message);
    }

    @Override
    public boolean handle(Update update, TelegramClient client, SessionWithState<SettingsData> session) throws TelegramApiException {
        if (!update.hasCallbackQuery()) {
            SettingsData data = session.getData();
            if (data.isComplete()) return true;
            if (step == Step.VALUE && data.getSelected().setting() instanceof PercentageSetting percentage
                    && update.hasMessage() && update.getMessage().hasText()) {
                String input = update.getMessage().getText();
                percentage.parseInput(input);
                data.setValue(input);
                return true;
            }
            return false;
        }
        client.execute(AnswerCallbackQuery.builder().callbackQueryId(update.getCallbackQuery().getId()).build());
        SettingsData data = session.getData();
        if (data.isComplete()) {
            return true;
        }
        String callback = update.getCallbackQuery().getData();
        if (callback == null || !callback.startsWith(token)) {
            return false;
        }
        String action = callback.substring(token.length());
        switch (step) {
            case SELECT -> {
                int index = index(action, "select:", data.getSettings().size());
                if (index >= 0) {
                    UserSetting<?> setting = data.getSettings().get(index);
                    data.setSelected(editor.getSetting(setting.key().name()));
                    step = Step.REVIEW;
                    token = newToken();
                }
            }
            case REVIEW -> {
                if (action.equals("keep")) {
                    data.setUnchanged(true);
                    return true;
                }
                if (action.equals("change")) {
                    step = Step.VALUE;
                    token = newToken();
                }
            }
            case VALUE -> {
                List<String> values = values(data);
                int index = index(action, "value:", values.size());
                if (index >= 0) {
                    data.setValue(values.get(index));
                    return true;
                }
            }
        }
        return false;
    }

    private List<String> values(SettingsData data) {
        return switch (data.getSelected().setting()) {
            case BooleanUserSetting ignored -> List.of("true", "false");
            case EnumUserSetting<?> setting -> setting.options().stream().map(Enum::name).toList();
            case PercentageSetting ignored -> List.of();
        };
    }

    public static String displayValue(Object value) {
        return switch (value) {
            case Boolean flag -> flag ? "Да" : "Нет";
            case Enum<?> option -> option.name();
            case Double fraction -> PercentageSetting.format(fraction);
            default -> throw new IllegalArgumentException("Unsupported setting value");
        };
    }

    private InlineKeyboardButton button(String title, String action) {
        return InlineKeyboardButton.builder().text(title).callbackData(token + action).build();
    }

    private int index(String action, String prefix, int size) {
        if (!action.startsWith(prefix)) {
            return -1;
        }
        try {
            int index = Integer.parseInt(action.substring(prefix.length()));
            return index >= 0 && index < size ? index : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private String newToken() {
        return UUID.randomUUID().toString().substring(0, 8) + ":setting:";
    }
}
