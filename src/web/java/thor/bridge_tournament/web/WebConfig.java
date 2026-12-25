package thor.bridge_tournament.web;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import thor.bridge_tournament.core.port.output.BoardResultSender;
import thor.bridge_tournament.localapi.ApiPaths;
import thor.bridge_tournament.localapi.LocalBoardResultSender;

@Configuration(proxyBeanMethods = false)
@EnableWebSocket
public class WebConfig implements WebMvcConfigurer {
    public static final String AUTH = "/api/auth";
    private static final String INDEX = "/index.html";
    private static final String[] PAGES = {"/", "/login", "/login/telegram", "/register", "/account", "/director", "/director/**"};

    @Bean
    @Primary
    @ConditionalOnProperty(name = "telegrambots.enabled", havingValue = "false")
    public BoardResultSender webDisabledNotifications() {
        return new LocalBoardResultSender();
    }

    @Bean
    public PasswordEncoder webPasswordEncoder() {
        return new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String page : PAGES) registry.addViewController(page).setViewName("forward:" + INDEX);
    }

    @Bean
    public WebSocketConfigurer directorSockets(DirectorUpdates updates) {
        return registry -> registry.addHandler(updates, DirectorUpdates.PATH, DirectorUpdates.PATH + "/{id}")
                .addInterceptors(updates);
    }

    @Bean
    @Order(0)
    @Profile("observability")
    public SecurityFilterChain metricsSecurity(HttpSecurity http, @Value("${management.server.port}") int port) throws Exception {
        return http.securityMatcher(request -> request.getLocalPort() == port)
                .authorizeHttpRequests(requests -> requests.requestMatchers(HttpMethod.GET,
                        "/actuator/prometheus", "/actuator/health").permitAll().anyRequest().denyAll())
                .build();
    }

    @Bean
    public SecurityFilterChain webSecurity(HttpSecurity http, WebAccounts accounts) throws Exception {
        CookieCsrfTokenRepository csrf = new CookieCsrfTokenRepository();
        csrf.setCookieName("bridge_api_csrf");
        csrf.setCookieCustomizer(cookie -> cookie.path("/api").sameSite("Strict").httpOnly(true));
        return http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .csrf(config -> config.csrfTokenRepository(csrf))
                .addFilterBefore(new DeviceAuthentication(accounts), AuthorizationFilter.class)
                .headers(headers -> headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                        "default-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, PAGES).permitAll()
                        .requestMatchers(HttpMethod.GET, INDEX, "/assets/**", "/favicon.svg", AUTH + "/session").permitAll()
                        .requestMatchers(HttpMethod.POST, AUTH + "/**").permitAll()
                        .requestMatchers(HttpMethod.POST, ApiPaths.DIRECTOR_TOURNAMENT + ApiPaths.PLAYERS).denyAll()
                        .requestMatchers("/api/director/**", "/api/users/by-surname", "/api/users/by-username",
                                "/api/tournaments/current/director/**", "/api/tournaments/current/boards/**",
                                "/api/tournaments/current/results/**", "/api/tournaments/current/team-results",
                                "/api/tournaments/current/meetings/**", "/api/tournaments/{id}/readiness",
                                "/api/tournaments/{id}/confirmations", "/api/tournaments/{id}/boards",
                                "/api/tournaments/{id}/boards/{number}/team-diagnostics",
                                "/api/tournaments/{id}/director/boards/{number}/meetings").authenticated()
                        .anyRequest().denyAll())
                .build();
    }
}
