package thor.bridge_tournament.presentation.telegram.handler;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.exceptions.TelegramApiException;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.domain.player.ProfileField;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.presentation.telegram.TelegramCommand;
import thor.bridge_tournament.presentation.telegram.TelegramUtils;
import thor.bridge_tournament.presentation.telegram.TournamentMessages;
import thor.bridge_tournament.presentation.telegram.session.CommandMenuSession;
import thor.bridge_tournament.presentation.telegram.session.CommandMenuSession.Choice;
import thor.bridge_tournament.presentation.telegram.session.TextInputSession;
import thor.bridge_tournament.presentation.telegram.session.UserSession;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class EditProfileCommandHandler implements CommandHandler {
    private final UserIdentityService identities;

    @Override
    public TelegramCommand getCommand() {
        return TelegramCommand.EDIT_PROFILE;
    }

    @Override
    public String getDescription() {
        return "Мои данные";
    }

    @Override
    public Optional<UserSession> handle(Update update, TelegramClient client, UUID userId) throws TelegramApiException {
        ExternalIdentity identity = new ExternalIdentity(IdentityProvider.TELEGRAM, TelegramUtils.getUser(update).getId().toString());
        UserDto profile = identities.getProfile(userId, identity);
        List<Choice> fields = Arrays.stream(ProfileField.values())
                .map(field -> new Choice(field.name(), label(field),
                        active -> openField(update, active, userId, identity, field)))
                .toList();
        CommandMenuSession session = new CommandMenuSession(update, fields);
        session.send(client, "Имя: %s\nФамилия: %s\nРазряд: %s\n\nЧто изменить?"
                .formatted(profile.name(), profile.surname(), value(profile, ProfileField.SPORT_CATEGORY)), false);
        return Optional.of(session);
    }

    private Optional<UserSession> openField(Update update, TelegramClient client, UUID userId, ExternalIdentity identity,
                                            ProfileField field) throws TelegramApiException {
        UserDto profile = identities.getProfile(userId, identity);
        long chatId = TelegramUtils.getChatId(update);
        CommandMenuSession session = new CommandMenuSession(update, List.of(
                new Choice("change", "Изменить", active -> {
                    String prompt = field == ProfileField.SPORT_CATEGORY
                            ? "Введите разряд числом от −5 до 5. Отправьте «-», чтобы вернуть значение по умолчанию."
                            : "Введите новое значение одним словом.";
                    TournamentMessages.send(active, chatId, prompt);
                    return Optional.of(new TextInputSession(update, (input, response) -> {
                        UserDto saved = identities.updateProfile(userId, identity, field, input);
                        TournamentMessages.send(response, chatId, "Сохранено. " + label(field) + ": " + value(saved, field));
                    }));
                }),
                new Choice("keep", "Оставить", ignored -> Optional.empty())));
        session.send(client, label(field) + ": " + value(profile, field), false);
        return Optional.of(session);
    }

    private static String label(ProfileField field) {
        return switch (field) {
            case NAME -> "Имя";
            case SURNAME -> "Фамилия";
            case SPORT_CATEGORY -> "Разряд";
        };
    }

    private static String value(UserDto profile, ProfileField field) {
        return switch (field) {
            case NAME -> profile.name();
            case SURNAME -> profile.surname();
            case SPORT_CATEGORY -> profile.sportCategory() == null ? "—" : profile.sportCategory().toString();
        };
    }
}
