package thor.bridge_tournament.localapi.security;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerExceptionResolver;
import thor.bridge_tournament.localapi.ApiPaths;
import thor.bridge_tournament.localapi.LocalApiApplication;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Configuration(proxyBeanMethods = false)
@Profile(LocalApiApplication.PROFILE)
@EnableConfigurationProperties(LocalApiAccounts.class)
public class LocalApiSecurity {
    private static final String LOCAL_ADMIN = "LOCAL_ADMIN";

    @Bean
    public SecurityFilterChain localApiSecurityFilterChain(HttpSecurity http, UserDetailsService localApiUsers,
            PasswordEncoder localApiPasswordEncoder,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) throws Exception {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(localApiUsers);
        provider.setPasswordEncoder(localApiPasswordEncoder);
        return http.authenticationProvider(provider)
                .authorizeHttpRequests(requests -> requests.requestMatchers(ApiPaths.ADMIN + "/**").hasRole(LOCAL_ADMIN)
                        .requestMatchers(ApiPaths.ROOT + "/**").authenticated().anyRequest().denyAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .csrf(csrf -> csrf.csrfTokenRepository(new CookieCsrfTokenRepository()))
                .httpBasic(basic -> basic.authenticationEntryPoint((request, response, error) -> {
                    response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"Bridge Local API\"");
                    resolver.resolveException(request, response, null,
                            new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Требуется вход в локальный API."));
                }))
                .exceptionHandling(errors -> errors.accessDeniedHandler((request, response, error) ->
                        resolver.resolveException(request, response, null,
                                new ResponseStatusException(HttpStatus.FORBIDDEN, "Нет доступа к операции или требуется актуальный CSRF-токен."))))
                .build();
    }

    @Bean
    public PasswordEncoder localApiPasswordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public UserDetailsService localApiUsers(LocalApiAccounts configuration, PasswordEncoder localApiPasswordEncoder) {
        if (configuration.accounts() == null || configuration.accounts().isEmpty()) {
            throw new IllegalStateException("Задайте хотя бы одну учётную запись в bridge.local-api.accounts.");
        }
        Map<String, ConfiguredAccount> accounts = new HashMap<>();
        for (LocalApiAccounts.Account account : configuration.accounts()) {
            if (account.name() == null || account.name().isBlank() || account.userId() == null
                    || account.password() == null || account.password().isBlank()) {
                throw new IllegalStateException("У локальной учётной записи должны быть имя, UUID пользователя и пароль.");
            }
            if (accounts.putIfAbsent(account.name(), new ConfiguredAccount(account.userId(),
                    localApiPasswordEncoder.encode(account.password()), account.admin())) != null) {
                throw new IllegalStateException("Имена локальных учётных записей должны быть уникальными.");
            }
        }
        return username -> {
            ConfiguredAccount account = accounts.get(username);
            if (account == null) {
                throw new UsernameNotFoundException("Локальная учётная запись не найдена.");
            }
            return new LocalPrincipal(username, account);
        };
    }

    private record ConfiguredAccount(UUID userId, String encodedPassword, boolean admin) {}

    public static final class LocalPrincipal extends User {
        private final UUID userId;

        private LocalPrincipal(String username, ConfiguredAccount account) {
            super(username, account.encodedPassword(),
                    account.admin() ? AuthorityUtils.createAuthorityList("ROLE_" + LOCAL_ADMIN) : AuthorityUtils.NO_AUTHORITIES);
            userId = account.userId();
        }

        public UUID getUserId() {
            return userId;
        }
    }
}
