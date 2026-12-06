package thor.bridge_tournament.infrastructure;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.telegram.telegrambots.client.okhttp.OkHttpTelegramClient;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.core.port.output.repository.TournamentActivityRepository;
import thor.bridge_tournament.presentation.html.HtmlProtocolCreator;
import thor.bridge_tournament.presentation.telegram.BoardResultMessages;

@Configuration
@Profile("!local-api")
public class TelegramDeliveryConfig {
    @Bean
    @Lazy
    public TelegramClient telegramClient(@Value("${bot.token}") String token) {
        return new OkHttpTelegramClient(token);
    }

    @Bean
    @Lazy
    public BoardResultSender boardResultSender(JdbcTemplate jdbc, TelegramClient client, HtmlProtocolCreator creator,
                                              TournamentActivityRepository activity) {
        return new TelegramBoardResultSender(jdbc, client, new BoardResultMessages(creator), activity::delivery);
    }
}
