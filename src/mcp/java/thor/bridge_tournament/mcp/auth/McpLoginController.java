package thor.bridge_tournament.mcp.auth;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.mcp.McpApplication;
import thor.bridge_tournament.mcp.McpProperties;
import thor.bridge_tournament.mcp.McpRoutes;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@Profile(McpApplication.PROFILE)
public class McpLoginController {
    private static final String TITLE = "Подключение BridgeTournament";
    private static final String EXPIRED = "Запрос истёк. Вернитесь в приложение и начните подключение заново.";
    private static final String PAGE = """
            <!doctype html>
            <html lang="ru">
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <meta name="referrer" content="no-referrer">
            <title>%s</title>
            <style>
              body { margin: 0; background: #f1f5f4; color: #172620; font: 1rem/1.5 system-ui, sans-serif }
              main { max-width: 32rem; margin: 12vh auto 0; padding: 2rem; background: white; border-radius: 0.75rem }
              h1 { margin-top: 0; font-size: 1.65rem; line-height: 1.2 }
              a, button { display: inline-block; padding: 0.65rem 1rem; border: 0; border-radius: 0.4rem;
                          background: #075648; color: white; font: inherit; text-decoration: none; cursor: pointer }
              input { max-width: 90%%; margin: 0.4rem 0; padding: 0.6rem; border: 1px solid #8a9a94;
                      border-radius: 0.35rem; font: inherit }
              @media (max-width: 39rem) { main { margin: 1.5rem } }
            </style>
            <main><h1>%s</h1>%s</main>
            </html>
            """;

    private final McpLoginRequests logins;
    private final McpProperties properties;
    private final McpTelegramConsentHandler telegramConsent;
    private final TelegramClient telegramClient;
    private final String botUsername;

    public McpLoginController(McpLoginRequests logins, McpProperties properties,
                              McpTelegramConsentHandler telegramConsent, TelegramClient telegramClient,
                              @Value("${bot.username}") String botUsername) {
        if (!botUsername.matches("@?[A-Za-z0-9_]{5,32}")) {
            throw new IllegalArgumentException("Set bot.username to the Telegram bot username");
        }
        this.logins = logins;
        this.properties = properties;
        this.telegramConsent = telegramConsent;
        this.telegramClient = telegramClient;
        this.botUsername = botUsername.replaceFirst("^@", "");
    }

    @GetMapping({McpRoutes.RESOURCE_METADATA, McpRoutes.RESOURCE_METADATA_ROOT})
    public Map<String, Object> protectedResource() {
        return Map.of("resource", properties.resource(), "authorization_servers", List.of(properties.issuer().toString()),
                "scopes_supported", List.of(McpSecurity.READ_SCOPE, McpSecurity.WRITE_SCOPE), "bearer_methods_supported", List.of("header"));
    }

    @GetMapping(value = McpRoutes.LOGIN, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> login(HttpServletRequest request, CsrfToken csrf) {
        McpLoginRequests.View login = logins.browserView(request);
        if (login == null) return page(HttpStatus.GONE, "<p>" + EXPIRED + "</p>");
        return switch (login.status()) {
            case WAITING, TELEGRAM_OPENED -> page(HttpStatus.OK, waitingPage(login, csrf));
            case APPROVED -> {
                String body = """
                        <p>Доступ разрешён для аккаунта %s. Возвращаемся в приложение.</p>
                        <form id="complete-login" method="post" action="%s">
                            <input type="hidden" name="%s" value="%s">
                            <button type="submit">Вернуться в приложение</button>
                        </form>
                        <script src="%s" defer></script>
                        """.formatted(escape(login.accountName()), McpRoutes.COMPLETE_LOGIN,
                        escape(csrf.getParameterName()), escape(csrf.getToken()), McpRoutes.COMPLETE_LOGIN_SCRIPT);
                URI callback = URI.create(login.redirectUri());
                yield page(HttpStatus.OK, body, "'self' " + callback.getScheme() + "://" + callback.getRawAuthority());
            }
            case DENIED -> {
                McpLoginRequests.View denied = logins.finishDenial(request);
                yield denied == null ? page(HttpStatus.GONE, "<p>" + EXPIRED + "</p>")
                        : redirect(McpAuthorizationFilter.errorRedirect(denied.redirectUri(), denied.oauthState(), "access_denied"));
            }
            case READY -> page(HttpStatus.CONFLICT, "<p>Запрос уже отправлен. Вернитесь в приложение.</p>");
        };
    }

    private String waitingPage(McpLoginRequests.View login, CsrfToken csrf) {
        String link = "https://t.me/" + botUsername + "?start=" + McpTelegramConsentHandler.DEEP_LINK_PREFIX + login.id();
        String telegramRequest = "";
        if (login.notificationRequested()) {
            telegramRequest = "<p>Проверьте личный чат с ботом. Если сообщение не пришло, откройте Telegram по ссылке ниже.</p>";
        } else if (login.status() == McpLoginRequests.Status.WAITING) {
            telegramRequest = """
                    <form id="telegram-request" method="post" action="%s"%s>
                        <input type="hidden" name="%s" value="%s">
                        <label for="telegram-username">Имя пользователя в Telegram</label><br>
                        <input id="telegram-username" name="username" value="%s" placeholder="@username"
                               maxlength="33" pattern="@?[A-Za-z0-9_]+" autocomplete="off" required>
                        <button type="submit">Прислать запрос в Telegram</button>
                    </form>
                    """.formatted(McpRoutes.SEND_LOGIN, login.usernameHint() != null ? " data-send-immediately" : "",
                    escape(csrf.getParameterName()), escape(csrf.getToken()),
                    login.usernameHint() == null ? "" : escape("@" + login.usernameHint()));
        }
        return """
                <p id="pending-login">Приложение «%s» запрашивает %s ваших турниров.</p>
                <p>В боте подтвердите запрос с кодом <strong>%s</strong>. Оставьте эту вкладку открытой.</p>
                %s
                <p><a href="%s" target="_blank" rel="noopener noreferrer">Продолжить в Telegram</a></p>
                <noscript><p><a href="%s">Проверить подтверждение</a></p></noscript>
                <script src="%s" defer></script>
                """.formatted(escape(login.clientName()), login.writable() ? "просмотр и изменение" : "просмотр",
                escape(login.checkCode()), telegramRequest, escape(link),
                McpRoutes.LOGIN, McpRoutes.COMPLETE_LOGIN_SCRIPT);
    }

    @PostMapping(value = McpRoutes.SEND_LOGIN, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> sendLogin(HttpServletRequest request, @RequestParam("username") String username) {
        String handle = McpTelegramConsentHandler.normalizeHandle(username);
        if (handle == null) return page(HttpStatus.BAD_REQUEST, "<p>Проверьте имя пользователя в Telegram.</p>"
                + "<p><a href=\"" + McpRoutes.LOGIN + "\">Вернуться к входу</a></p>");
        UUID requestId = logins.claimBrowserNotification(request);
        if (requestId != null) telegramConsent.requestThroughBrowser(requestId, handle, telegramClient);
        return redirect(McpRoutes.LOGIN);
    }

    @GetMapping(McpRoutes.LOGIN_STATE)
    public ResponseEntity<Void> loginState(HttpServletRequest request) {
        McpLoginRequests.View login = logins.browserView(request);
        HttpStatus status = login == null ? HttpStatus.GONE : switch (login.status()) {
            case WAITING, TELEGRAM_OPENED -> HttpStatus.NO_CONTENT;
            default -> HttpStatus.OK;
        };
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping(value = McpRoutes.COMPLETE_LOGIN_SCRIPT, produces = "text/javascript")
    public String completeLoginScript() {
        return """
                const form = document.getElementById('complete-login')
                    ?? document.querySelector('#telegram-request[data-send-immediately]');
                if (form) {
                    form.requestSubmit();
                } else if (document.getElementById('pending-login')) {
                    const checkDecision = async () => {
                        try {
                            const reply = await fetch('%s', {cache: 'no-store'});
                            if (reply.status === 200 || reply.status === 410) {
                                window.location.reload();
                                return;
                            }
                        } catch {
                            // A temporary connection failure should not replace the login page.
                        }
                        window.setTimeout(checkDecision, 3000);
                    };
                    window.setTimeout(checkDecision, 3000);
                }
                """.formatted(McpRoutes.LOGIN_STATE);
    }

    @PostMapping(value = McpRoutes.COMPLETE_LOGIN, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> complete(HttpServletRequest request) {
        String query = logins.prepareAuthorization(request);
        return query == null ? page(HttpStatus.GONE, "<p>" + EXPIRED + "</p>")
                : redirect(McpRoutes.AUTHORIZE + "?" + query);
    }

    private static ResponseEntity<String> page(HttpStatus status, String body) {
        return page(status, body, "'self'");
    }

    private static ResponseEntity<String> page(HttpStatus status, String body, String formAction) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).contentType(MediaType.TEXT_HTML)
                .header("Content-Security-Policy",
                        "default-src 'none'; script-src 'self'; connect-src 'self'; style-src 'unsafe-inline'; form-action "
                                + formAction + "; base-uri 'none'; frame-ancestors 'none'")
                .body(PAGE.formatted(TITLE, TITLE, body));
    }

    private static ResponseEntity<String> redirect(String location) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).cacheControl(CacheControl.noStore())
                .location(URI.create(location)).build();
    }

    private static String escape(String text) {
        return HtmlUtils.htmlEscape(text == null ? "ваш аккаунт" : text);
    }
}
