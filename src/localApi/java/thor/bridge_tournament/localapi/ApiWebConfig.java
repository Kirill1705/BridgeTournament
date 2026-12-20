package thor.bridge_tournament.localapi;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.format.FormatterRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import thor.bridge_tournament.core.domain.tournament.CountType;
import thor.bridge_tournament.core.service.access.TournamentOperationsAccess;
import thor.bridge_tournament.core.service.access.TournamentOperationsQueries;

import java.util.Locale;

@Configuration(proxyBeanMethods = false)
@Import({TournamentOperationsAccess.class, TournamentOperationsQueries.class})
public class ApiWebConfig implements WebMvcConfigurer {
    @Override
    public void addFormatters(FormatterRegistry registry) {
        registry.addConverter(String.class, CountType.class,
                value -> CountType.fromStandardName(value.toUpperCase(Locale.ROOT)));
    }
}
