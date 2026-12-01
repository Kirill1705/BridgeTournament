package thor.bridge_tournament.presentation.telegram.session;

import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.input.SettingsEditor;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.session.state.settings.SettingsData;
import thor.bridge_tournament.presentation.telegram.session.state.settings.SettingsState;

public class SettingsSession extends AbstractSessionWithState<SettingsData> {
    private final SettingsEditor editor;
    private final long telegramUserId;
    private final long chatId;
    private boolean applied;

    public SettingsSession(SettingsEditor editor, Update update, TelegramClient client) {
        super(new SettingsState(editor), update, client, new SettingsData(editor.settings()));
        this.editor = editor;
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

    @Override
    protected void finishInteractiveChain(long chatId, TelegramClient client) throws TelegramApiException {
        SettingsData data = getData();
        if (!data.isUnchanged() && !applied) {
            editor.setSetting(data.getSelected().setting().key().name(), data.getValue());
            applied = true;
        }
        Object value = data.isUnchanged() ? data.getSelected().value()
                : data.getSelected().setting().parseInput(data.getValue());
        String text = (data.isUnchanged() ? "Значение оставлено: " : "Настройка сохранена: ")
                + data.getSelected().setting().title() + " — " + SettingsState.displayValue(value) + ".";
        client.execute(SendMessage.builder().chatId(chatId).text(text).build());
    }
}
