package thor.bridge_tournament.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import thor.bridge_tournament.core.domain.player.User;
import thor.bridge_tournament.core.exception.AccountLinkException;
import thor.bridge_tournament.core.exception.DomainException;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.service.access.OperationLogContext;
import thor.bridge_tournament.presentation.DomainErrorMessages;
import thor.bridge_tournament.web.WebRateLimits.Action;
import thor.bridge_tournament.web.LoginRequests.Channel;
import thor.bridge_tournament.web.LoginRequests.Link;
import thor.bridge_tournament.web.LoginRequests.Proof;
import thor.bridge_tournament.web.LoginRequests.Ticket;
import thor.bridge_tournament.web.LoginRequests.View;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping(WebConfig.AUTH)
public class AuthController {
    private static final Logger LOG = LoggerFactory.getLogger(AuthController.class);
    public static final String DEVICE = "bridge_device";
    private static final String REQUEST = "bridge_login";
    private static final String ERROR = "message";
    private static final String WEB = "web";
    private final WebRateLimits limits;
    private final LoginRequests logins;
    private final WebAccounts accounts;
    private final int passwordMinLength;
    private final String bot;

    public AuthController(LoginRequests logins, WebAccounts accounts, WebRateLimits limits,
                          @Value("${bridge.web.password-min-length}") int passwordMinLength,
                          @Value("${bot.username}") String bot, @Value("${telegrambots.enabled}") boolean enabled) {
        this.logins = logins;
        this.limits = limits;
        this.accounts = accounts;
        if (passwordMinLength < 1) throw new IllegalArgumentException("Минимальная длина пароля должна быть положительной.");
        this.passwordMinLength = passwordMinLength;
        this.bot = enabled && bot.matches("[A-Za-z0-9_]{5,32}") ? bot : null;
    }

    @GetMapping("/session")
    public Session session(@CookieValue(name = DEVICE, required = false) String device,
                           @CookieValue(name = REQUEST, required = false) String key,
                           CsrfToken csrf, HttpServletRequest request, HttpServletResponse response) {
        WebAccounts.Profile profile = accounts.resume(device);
        if (device != null) cookie(DEVICE, profile == null ? null : device, request, response);
        View pending = logins.view(key, profile == null ? null : device);
        if (profile != null && pending != null && pending.purpose() == LoginRequests.Purpose.LOGIN) pending = null;
        String link = pending != null && pending.stage() == LoginRequests.Stage.TELEGRAM && bot != null
                ? "https://t.me/" + bot + "?start=" + TelegramLogin.LINK_PREFIX + pending.id() : null;
        LOG.debug("web_session_checked actor_id={} pending={}", profile == null ? null : profile.id(),
                pending == null ? null : pending.stage());
        return new Session(profile, pending, link, bot != null, passwordMinLength, csrf.getHeaderName(), csrf.getToken());
    }

    @PostMapping("/methods")
    public WebAccounts.Methods methods(@RequestBody @Valid Name form, HttpServletRequest request) {
        limits.check(Action.LOOKUP, request.getRemoteAddr());
        return accounts.methods(form.surname(), form.name());
    }

    @PostMapping("/login")
    public void login(@RequestBody @Valid AccountForm form, @CookieValue(name = REQUEST, required = false) String key,
                      @CookieValue(name = DEVICE, required = false) String device,
                      HttpServletRequest request, HttpServletResponse response) {
        limits.check(Action.LOGIN, request.getRemoteAddr());
        if (form.password() == null || form.password().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Введите пароль.");
        }
        UUID id = UUID.randomUUID();
        try (OperationLogContext.Scope ignored = OperationLogContext.open(WEB, id.toString())) {
            String token = limits.login(form.surname(), form.name(),
                    () -> accounts.login(id, form.surname(), form.name(), form.password(), device));
            signedIn(token, key, request, response);
        }
    }

    @PostMapping("/register")
    public void register(@RequestBody @Valid AccountForm form, @CookieValue(name = REQUEST, required = false) String key,
                         @CookieValue(name = DEVICE, required = false) String device,
                         HttpServletRequest request, HttpServletResponse response) {
        limits.check(Action.REGISTRATION, request.getRemoteAddr());
        String password = validateNewPassword(form.password());
        UUID id = UUID.randomUUID();
        try (OperationLogContext.Scope ignored = OperationLogContext.open(WEB, id.toString())) {
            String token = limits.password(() -> accounts.register(id, form.profile(), password, device));
            signedIn(token, key, request, response);
        }
    }

    private String validateNewPassword(String password) {
        if (password == null || password.codePointCount(0, password.length()) < passwordMinLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Слишком короткий пароль. Минимум символов — " + passwordMinLength + ".");
        }
        return password;
    }

    @PostMapping("/link")
    public void link(@RequestBody @Valid LinkForm form, @CookieValue(name = REQUEST, required = false) String key,
                     @CookieValue(name = DEVICE, required = false) String device,
                     HttpServletRequest request, HttpServletResponse response) {
        checkTelegram(request);
        if (form.target() == Channel.PASSWORD) validateNewPassword(form.password());
        Link link = limits.password(() -> accounts.prepareLink(device, form.target(), form.password()));
        cookie(REQUEST, logins.begin(key, link).key(), request, response);
    }

    private void checkTelegram(HttpServletRequest request) {
        if (bot == null) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Вход через Telegram отключён.");
        limits.check(Action.TELEGRAM, request.getRemoteAddr());
    }

    @PostMapping("/telegram")
    public void telegram(@CookieValue(name = REQUEST, required = false) String key,
                         HttpServletRequest request, HttpServletResponse response) {
        checkTelegram(request);
        Ticket ticket = logins.begin(key, null);
        cookie(REQUEST, ticket.key(), request, response);
    }

    @PostMapping("/telegram/check")
    public void check(@CookieValue(name = REQUEST, required = false) String key,
                      @CookieValue(name = DEVICE, required = false) String device,
                      HttpServletRequest request, HttpServletResponse response) {
        Proof proof = logins.poll(key, device);
        if (proof == null) {
            response.setStatus(HttpStatus.ACCEPTED.value());
            return;
        }
        if (proof.link() != null) {
            cookie(REQUEST, null, request, response);
            try (OperationLogContext.Scope ignored = OperationLogContext.open(WEB, proof.id().toString())) {
                accounts.finishLink(proof, device);
            }
        } else {
            finishTelegram(proof, null, device, request, response);
        }
    }

    @PostMapping("/telegram/register")
    public void registerTelegram(@RequestBody @Valid AccountForm form, @CookieValue(name = REQUEST, required = false) String key,
                                 @CookieValue(name = DEVICE, required = false) String device,
                                 HttpServletRequest request, HttpServletResponse response) {
        limits.check(Action.REGISTRATION, request.getRemoteAddr());
        UserDto user = form.profile();
        finishTelegram(logins.takeRegistration(key), user, device, request, response);
    }

    private void finishTelegram(Proof proof, UserDto user, String previous, HttpServletRequest request, HttpServletResponse response) {
        String token;
        try (OperationLogContext.Scope ignored = OperationLogContext.open(WEB, proof.id().toString())) {
            token = accounts.telegram(proof, user, previous);
        }
        if (token == null) {
            cookie(REQUEST, logins.registration(proof).key(), request, response);
        } else {
            signedIn(token, null, request, response);
        }
    }

    private void signedIn(String token, String key, HttpServletRequest request, HttpServletResponse response) {
        logins.cancel(key);
        cookie(REQUEST, null, request, response);
        cookie(DEVICE, token, request, response);
    }

    @PostMapping("/cancel")
    public void cancel(@CookieValue(name = REQUEST, required = false) String key,
                       HttpServletRequest request, HttpServletResponse response) {
        logins.cancel(key);
        cookie(REQUEST, null, request, response);
    }

    @PostMapping("/logout")
    public void logout(@CookieValue(name = DEVICE, required = false) String device,
                       @CookieValue(name = REQUEST, required = false) String key,
                       @RequestParam(defaultValue = "false") boolean all,
                       HttpServletRequest request, HttpServletResponse response) {
        if (all) accounts.logoutEverywhere(device);
        else accounts.logout(device);
        cancel(key, request, response);
        cookie(DEVICE, null, request, response);
    }

    private static void cookie(String name, String value, HttpServletRequest request, HttpServletResponse response) {
        boolean device = name.equals(DEVICE);
        Duration age = device ? WebAccounts.SESSION_LIFETIME : LoginRequests.LIFETIME;
        ResponseCookie cookie = ResponseCookie.from(name, value == null ? "" : value)
                .httpOnly(true).secure(request.isSecure()).sameSite("Lax").path(device ? "/api" : WebConfig.AUTH)
                .maxAge(value == null ? Duration.ZERO : age).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders()).body(Map.of(ERROR, error.getReason()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid() {
        return ResponseEntity.badRequest().body(Map.of(ERROR, "Проверьте заполненные поля."));
    }

    @ExceptionHandler(AccountLinkException.class)
    public ResponseEntity<Map<String, String>> linkConflict(AccountLinkException error) {
        LOG.info("web_link_rejected reason={}", error.getReason());
        String message = switch (error.getReason()) {
            case ACCOUNT_LINKED, USERNAME_LINKED -> "Этот аккаунт уже связан с другим профилем. Обратитесь к администратору.";
            case PROVIDER_ALREADY_LINKED -> DomainErrorMessages.describe(error);
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(ERROR, message));
    }

    @ExceptionHandler(DomainException.class)
    public ResponseEntity<Map<String, String>> invalidProfile(DomainException error) {
        return ResponseEntity.unprocessableContent().body(Map.of(ERROR, DomainErrorMessages.describe(error)));
    }

    public record Name(@NotBlank @Size(max = 30) String surname, @NotBlank @Size(max = 30) String name) {}

    public record LinkForm(@NotNull Channel target, @NotNull String password) {
        @Override
        public String toString() {
            return "LinkForm[target=" + target + "]";
        }
    }

    public record AccountForm(@NotBlank @Size(max = 30) String surname, @NotBlank @Size(max = 30) String name,
                              String password, @DecimalMin("-5") @DecimalMax("5") Double sportCategory) {
        public AccountForm {
            if (surname != null) surname = surname.strip();
            if (name != null) name = name.strip();
        }

        private UserDto profile() {
            return new UserDto(null, null, User.requireSingleWordName(name), User.requireSingleWordName(surname), sportCategory);
        }

        @Override
        public String toString() {
            return "AccountForm[redacted]";
        }
    }

    public record Session(WebAccounts.Profile profile, View pending, String telegramLink, boolean telegramEnabled,
                          int passwordMinLength, String csrfHeader, String csrfToken) {}
}
