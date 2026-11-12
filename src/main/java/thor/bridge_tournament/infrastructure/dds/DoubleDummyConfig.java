package thor.bridge_tournament.infrastructure.dds;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import thor.bridge_tournament.core.port.input.BoardAnalysisService;
import thor.bridge_tournament.core.port.output.BoardAnalysisCalculator;

import java.time.Duration;

@Configuration
public class DoubleDummyConfig {
    @Bean
    @ConditionalOnProperty(name = "bridge.double-dummy.disabled", havingValue = "true")
    public BoardAnalysisCalculator disabledBoardAnalysisCalculator() {
        return new DisabledBoardAnalysisCalculator();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(name = "bridge.double-dummy.disabled", havingValue = "false", matchIfMissing = true)
    public AsyncBoardAnalysisCalculator boardAnalysisCalculator(BoardAnalysisService results,
            @Value("${bridge.double-dummy.library-path:}") String libraryPath,
            @Value("${bridge.double-dummy.timeout-seconds:10}") int timeoutSeconds,
            @Value("${bridge.double-dummy.queue-capacity:32}") int queueCapacity) {
        return new AsyncBoardAnalysisCalculator(new DdsJavaSolver(libraryPath), results, Duration.ofSeconds(timeoutSeconds), queueCapacity);
    }
}
