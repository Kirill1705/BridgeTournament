package thor.bridge_tournament.web;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.server.ResponseStatusException;
import org.telegram.telegrambots.longpolling.starter.TelegramBotInitializer;
import org.telegram.telegrambots.meta.api.methods.send.SendMessage;
import org.telegram.telegrambots.meta.api.objects.CallbackQuery;
import org.telegram.telegrambots.meta.api.objects.Update;
import org.telegram.telegrambots.meta.api.objects.User;
import org.telegram.telegrambots.meta.api.objects.chat.Chat;
import org.telegram.telegrambots.meta.api.objects.message.Message;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.generics.TelegramClient;
import thor.bridge_tournament.BridgeTournamentApplication;
import thor.bridge_tournament.core.domain.identity.ExternalIdentity;
import thor.bridge_tournament.core.domain.identity.IdentityProvider;
import thor.bridge_tournament.core.port.dto.UserDto;
import thor.bridge_tournament.core.port.input.UserIdentityService;
import thor.bridge_tournament.core.port.input.UserService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ActiveProfiles({"test", "web"})
@SpringBootTest(classes = BridgeTournamentApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"telegrambots.enabled=true", "bot.token=test-token", "bot.username=BridgeTestBot",
                "bridge.web.requests-per-minute=100", "bridge.web.password-min-length=7",
                "spring.datasource.url=jdbc:tc:postgresql:15-alpine:///web_auth"})
public class WebLoginTests {
    private static final String LOGIN = "/login";
    private static final String LOGOUT = "/logout";
    private static final String LINK = "/link";
    private static final String METHODS = "methods";
    private static final String PASSWORD_KEY = "password";
    private static final String TELEGRAM_KEY = "telegram";
    private static final String TARGET = "target";
    private static final String ADD_PASSWORD = "PASSWORD";
    private static final String LINK_TELEGRAM = "TELEGRAM";
    private static final String TELEGRAM_REGISTER = "/telegram/register";
    private static final String REGISTER = "/register";
    private static final String TELEGRAM = "/telegram";
    private static final String CHECK = "/telegram/check";
    private static final String PROFILE = "profile";
    private static final String PENDING = "pending";
    private static final String STAGE = "stage";
    private static final String DEVICE = "bridge_device";
    private static final String PASSWORD = "1234567";
    private static final String ID = "id";
    private static final String SURNAME = "Иванов";
    private static final String NAME = "Иван";
    private static final String PRIVATE = "private";
    private static final Map<String, String> DETAILS = Map.of("name", NAME, "surname", SURNAME);

    @MockitoBean private TelegramClient telegram;
    @MockitoBean private TelegramBotInitializer initializer;
    @Autowired private PasswordEncoder passwords;
    @LocalServerPort private int port;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebAccounts accounts;
    @Autowired private ObjectMapper json;
    @Autowired private TelegramLogin handler;
    @Autowired private UserIdentityService identities;
    @Autowired private UserService users;

    @Test
    public void servesReactDeepLinksAndDeniesBridgeRoutesAndUnprotectedWrites() throws Exception {
        var browser = new Browser();
        for (String page : List.of("/", LOGIN, "/login/telegram", REGISTER, "/account")) {
            HttpResponse<String> response = browser.get(page);
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("id=\"root\""));
        }
        assertEquals(403, browser.get("/api/tournaments").statusCode());
        assertEquals(403, browser.get("/api/admin/users").statusCode());
        assertEquals(403, browser.get("/login/email").statusCode());
        browser.post(REGISTER, credentials(SURNAME, NAME, PASSWORD), 403);
        browser.post(LOGIN, DETAILS, 403);
        browser.session();
        browser.post("/email", Map.of(), 404);
    }

    @Test
    public void registrationRequiresBothNamesAndSevenCharactersWithoutComplexityRules() throws Exception {
        var browser = new Browser();
        assertEquals(7, browser.session().path("passwordMinLength").asInt());
        browser.post(REGISTER, DETAILS, 400);
        browser.post(REGISTER, Map.of("name", NAME, "password", PASSWORD), 400);
        browser.post(REGISTER, Map.of("surname", SURNAME, "password", PASSWORD), 400);
        browser.post(REGISTER, credentials("   ", NAME, PASSWORD), 400);
        browser.post(REGISTER, credentials(SURNAME, "Два слова", PASSWORD), 422);
        browser.post(REGISTER, credentials(SURNAME, NAME, "123456"), 400);
        browser.post(REGISTER, credentials(SURNAME, NAME, "12345😀"), 400);
        assertTrue(browser.session().path(PROFILE).isNull());
        browser.post(REGISTER, credentials("  Иванов ", " Иван ", PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(NAME, profile.path("name").asString());
        assertEquals(SURNAME, profile.path("surname").asString());
        assertEquals("PASSWORD", profile.path("channel").asString());
        assertFalse(profile.has("password"));
        assertFalse(profile.has("passwordHash"));
        UUID user = UUID.fromString(profile.path(ID).asString());
        String hash = jdbc.queryForObject("SELECT password_hash FROM web_password_accounts WHERE user_id = ?", String.class, user);
        assertNotEquals(PASSWORD, hash);
        assertTrue(passwords.matches(PASSWORD, hash));
    }

    @Test
    public void sessionSurvivesAYearAndExpiresAfterFourHundredIdleDays() throws Exception {
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Белов", NAME, PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        HttpCookie device = browser.device();
        assertTrue(device.isHttpOnly());
        assertEquals(400L * 86400, device.getMaxAge(), 5);
        UUID id = UUID.fromString(profile.path(ID).asString());
        byte[] digest = jdbc.queryForObject("SELECT token_hash FROM web_sessions WHERE user_id = ?", byte[].class, id);
        assertArrayEquals(WebSecrets.hash(device.getValue()), digest);
        jdbc.update("""
                UPDATE web_sessions SET created_at = now() - interval '366 days', last_seen_at = now() - interval '366 days'
                WHERE user_id = ?
                """, id);
        assertEquals(profile, browser.session().path(PROFILE));
        assertTrue(jdbc.queryForObject("SELECT last_seen_at > created_at + interval '365 days' FROM web_sessions WHERE user_id = ?",
                Boolean.class, id));
        assertEquals(400L * 86400, browser.device().getMaxAge(), 5);
        jdbc.update("UPDATE web_sessions SET last_seen_at = now() - interval '401 days' WHERE user_id = ?", id);
        assertTrue(browser.session().path(PROFILE).isNull());
        accounts.deleteExpiredSessions();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM web_sessions WHERE user_id = ?", Integer.class, id));
    }

    @Test
    public void duplicateCannotChangePasswordAndLoginIgnoresNameCaseOnly() throws Exception {
        var first = new Browser();
        first.session();
        String password = " пар оль ";
        first.post(REGISTER, credentials("Петров", NAME, password), 200);
        JsonNode profile = first.session().path(PROFILE);
        var second = new Browser();
        second.session();
        second.post(REGISTER, credentials(" пЕТРОВ ", "иВАН", PASSWORD), 409);
        String error = second.post(LOGIN, credentials("Петров", NAME, PASSWORD), 401);
        assertEquals(error, second.post(LOGIN, credentials("Неттакого", NAME, PASSWORD), 401));
        second.post(LOGIN, credentials("Петров", NAME, password.strip()), 401);
        assertTrue(second.session().path(PROFILE).isNull());
        second.post(LOGIN, credentials("пЕТРОВ", " иван ", password), 200);
        assertEquals(profile, second.session().path(PROFILE));
        first.post(LOGOUT, Map.of(), 200);
        assertTrue(first.session().path(PROFILE).isNull());
        assertEquals(profile, second.session().path(PROFILE));
        first.post(LOGIN, credentials("Петров", NAME, password), 200);
        second.post("/logout?all=true", Map.of(), 200);
        assertTrue(first.session().path(PROFILE).isNull());
        assertTrue(second.session().path(PROFILE).isNull());
        second.post(REGISTER, credentials("Петров", "Пётр", PASSWORD), 200);
    }

    @Test
    public void concurrentRegistrationsCreateOnlyOneProfile() throws Exception {
        var first = new Browser();
        var second = new Browser();
        first.session();
        second.session();
        var start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = pool.submit(() -> {
                start.await();
                return first.request(REGISTER, credentials("Соколов", NAME, PASSWORD)).statusCode();
            });
            Future<Integer> two = pool.submit(() -> {
                start.await();
                return second.request(REGISTER, credentials("соколов", "ИВАН", PASSWORD)).statusCode();
            });
            start.countDown();
            assertEquals(List.of(200, 409), List.of(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS))
                    .stream().sorted().toList());
        }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE lower(surname) = 'соколов'", Integer.class));
    }

    @Test
    public void telegramAndPasswordRegistrationCannotClaimEachOthersNames() throws Exception {
        long existing = 9876546;
        UUID id = identities.register(identity(existing), new UserDto(null, null, "Алла", "Соколова", 3.5));
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("СОКОЛОВА", "алла", PASSWORD), 409);
        browser.post(LOGIN, credentials("Соколова", "Алла", PASSWORD), 401);
        assertEquals(id, identities.resolve(identity(existing), null).orElseThrow());
        browser.post(REGISTER, credentials("Сидоров", NAME, PASSWORD), 200);
        browser.post(LOGOUT, Map.of(), 200);
        long newcomer = 9876547;
        browser.post(TELEGRAM_REGISTER, DETAILS, 410);
        decide(browser.telegramButton(newcomer, 0), newcomer);
        browser.post(CHECK, Map.of(), 200);
        browser.post(TELEGRAM_REGISTER, Map.of("surname", "сидоров", "name", NAME), 409);
        assertTrue(browser.session().path(PROFILE).isNull());
        assertTrue(identities.resolve(identity(newcomer), null).isEmpty());
    }

    @Test
    public void passwordRequestsAreRateLimited() {
        var limiter = new LoginRequests(1);
        limiter.checkLookupRate("localhost");
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> limiter.checkLookupRate("localhost")).getStatusCode().value());
        limiter.checkRate("localhost", LoginRequests.Channel.PASSWORD);
        assertEquals(429, assertThrows(ResponseStatusException.class,
                () -> limiter.checkRate("localhost", LoginRequests.Channel.PASSWORD)).getStatusCode().value());
    }

    @Test
    public void addPasswordRequiresTheOriginalTelegramChatAndFreshConfirmation() {
        var requests = new LoginRequests(10);
        String device = WebSecrets.token();
        long telegramId = 9876556;
        var link = new LoginRequests.Link(UUID.randomUUID(), WebSecrets.hash(device), telegramId, "test-hash");
        LoginRequests.Ticket ticket = requests.begin(null, link);
        UUID requestId = ticket.view().id();
        assertNull(requests.bind(requestId, telegramId + 1));
        assertFalse(requests.decide(requestId, telegramId, null, true));
        assertEquals(LoginRequests.Purpose.ADD_PASSWORD, requests.bind(requestId, telegramId).purpose());
        requests.cancel(ticket.key());
        assertFalse(requests.decide(requestId, telegramId, null, true));
        assertThrows(ResponseStatusException.class, () -> requests.poll(ticket.key(), device));
    }

    @Test
    public void offlineNamesakesDoNotHideTelegramOrReceiveTheOwnersPassword() throws Exception {
        String surname = "Зайцев";
        long telegramId = 9876557;
        var details = new UserDto(null, null, NAME, surname, 2.5);
        var browser = new Browser();
        browser.session();
        users.register(details);
        users.register(details);
        browser.assertMethods(surname, false, false);
        browser.post(REGISTER, credentials(surname, NAME, PASSWORD), 409);

        UUID owner = identities.register(identity(telegramId), details);
        browser.assertMethods(" ЗАЙЦЕВ ", false, true);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(owner.toString(), browser.session().path(PROFILE).path(ID).asString());
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(LOGOUT, Map.of(), 200);
        browser.assertMethods(surname, true, true);
        browser.post(LOGIN, credentials(surname, NAME, PASSWORD), 200);
        assertEquals(owner.toString(), browser.session().path(PROFILE).path(ID).asString());
        assertEquals(3, jdbc.queryForObject("SELECT count(*) FROM users WHERE surname = ? AND NOT removed", Integer.class, surname));
    }

    @Test
    public void twoProfilesWithAccessAreStillAmbiguousAndCannotShareAPasswordLogin() throws Exception {
        String surname = "Быков";
        long telegramId = 9876558;
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials(surname, NAME, PASSWORD), 200);
        String passwordOwner = browser.session().path(PROFILE).path(ID).asString();
        browser.post(LOGOUT, Map.of(), 200);
        UUID telegramOwner = identities.register(identity(telegramId), new UserDto(null, null, NAME, surname, 2.5));
        browser.assertMethods(surname, false, false);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(telegramOwner.toString(), browser.session().path(PROFILE).path(ID).asString());
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 409);
        browser.post(LOGOUT, Map.of(), 200);
        browser.post(LOGIN, credentials(surname, NAME, PASSWORD), 200);
        assertEquals(passwordOwner, browser.session().path(PROFILE).path(ID).asString());
    }

    @Test
    public void telegramOwnerSetsFirstPasswordAfterApprovalAndKeepsSameProfile() throws Exception {
        long telegramId = 9876550;
        UUID user = identities.register(identity(telegramId), new UserDto(null, null, NAME, "Громов", 2.5));
        var browser = new Browser();
        browser.session();
        browser.assertMethods(" ГРОМОВ ", false, true);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 401);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, "123456"), 400);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, PASSWORD), 200);
        assertEquals("ADD_PASSWORD", browser.session().path(PENDING).path("purpose").asString());
        String confirmation = browser.prompt(telegramId, 0);
        decide(confirmation, telegramId + 1);
        browser.post(CHECK, Map.of(), 202);
        browser.assertMethods("Громов", false, true);
        decide(confirmation, telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.post(CHECK, Map.of(), 410);
        browser.post(LINK, Map.of(TARGET, ADD_PASSWORD, PASSWORD_KEY, "other-secret"), 409);
        browser.assertMethods("Громов", true, true);
        browser.post(LOGOUT, Map.of(), 200);
        browser.post(LOGIN, credentials("Громов", NAME, PASSWORD), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(user.toString(), profile.path(ID).asString());
        assertEquals(2.5, profile.path("sportCategory").asDouble());
        assertTrue(profile.path(METHODS).path(TELEGRAM_KEY).asBoolean());
    }

    @Test
    public void passwordOwnerLinksTelegramWithoutUsernameAfterPasswordAndBotConfirmation() throws Exception {
        long telegramId = 9876551;
        var browser = new Browser();
        browser.session();
        browser.assertMethods("Волков", false, false);
        browser.post(REGISTER, credentials("Волков", NAME, PASSWORD), 200);
        String userId = browser.session().path(PROFILE).path(ID).asString();
        browser.assertMethods("волков", true, false);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, "wrong-password"), 401);
        assertTrue(browser.session().path(PENDING).isNull());
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        String approval = browser.prompt(telegramId, 0);
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
        decide(approval, telegramId);
        browser.post(CHECK, Map.of(), 200);
        browser.assertMethods("волков", true, true);
        assertEquals(userId, identities.resolve(identity(telegramId), null).orElseThrow().toString());
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 409);
        browser.post(LOGOUT, Map.of(), 200);
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        assertEquals(userId, browser.session().path(PROFILE).path(ID).asString());
    }

    @Test
    public void linkingDoesNotMergeAnotherTelegramProfileOrReplacePassword() throws Exception {
        long taken = 9876552;
        UUID existing = identities.register(identity(taken), new UserDto(null, null, NAME, "Котов", 1.0));
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Титов", NAME, PASSWORD), 200);
        JsonNode original = browser.session().path(PROFILE);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(taken, 0), taken);
        browser.post(CHECK, Map.of(), 409);
        assertEquals(existing, identities.resolve(identity(taken), null).orElseThrow());
        assertEquals(original, browser.session().path(PROFILE));
        browser.assertMethods("Котов", false, true);
        browser.assertMethods("Титов", true, false);
    }

    @Test
    public void reservedUsernameCannotBeClaimedByAnotherProfileAndRightfulOwnerCanFinishLinking() throws Exception {
        var owner = new Browser();
        var other = new Browser();
        owner.session();
        other.session();
        owner.post(REGISTER, credentials("Зимин", NAME, PASSWORD), 200);
        UUID userId = UUID.fromString(owner.session().path(PROFILE).path(ID).asString());
        String username = "Bridge_Test_Reserved";
        long telegramId = 9876555;
        identities.linkByUsername(userId, IdentityProvider.TELEGRAM, username);
        other.post(REGISTER, credentials("Летин", NAME, PASSWORD), 200);
        other.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(other.prompt(telegramId, 0), telegramId, username);
        other.post(CHECK, Map.of(), 409);
        assertTrue(identities.findLinkedAccount(userId, IdentityProvider.TELEGRAM).isEmpty());
        owner.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(owner.prompt(telegramId, 0), telegramId, username);
        owner.post(CHECK, Map.of(), 200);
        assertEquals(identity(telegramId), identities.findLinkedAccount(userId, IdentityProvider.TELEGRAM).orElseThrow());
        assertEquals(userId, identities.resolve(identity(telegramId), username).orElseThrow());
    }

    @Test
    public void approvalCannotBeUsedFromAnotherDeviceOrAfterRevocation() throws Exception {
        long telegramId = 9876553;
        var first = new Browser();
        var other = new Browser();
        first.session();
        other.session();
        Map<String, String> login = credentials("Крылов", NAME, PASSWORD);
        first.post(REGISTER, login, 200);
        other.post(LOGIN, login, 200);
        first.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(first.prompt(telegramId, 0), telegramId);
        String firstToken = first.device().getValue();
        first.device().setValue(other.device().getValue());
        first.post(CHECK, Map.of(), 403);
        first.device().setValue(firstToken);
        other.post("/logout?all=true", Map.of(), 200);
        first.post(CHECK, Map.of(), 401);
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
    }

    @Test
    public void declinedLinkDoesNotSignOutOrChangeProfile() throws Exception {
        long telegramId = 9876554;
        var browser = new Browser();
        browser.session();
        browser.post(REGISTER, credentials("Андреев", NAME, PASSWORD), 200);
        JsonNode original = browser.session().path(PROFILE);
        browser.post(LINK, Map.of(TARGET, LINK_TELEGRAM, PASSWORD_KEY, PASSWORD), 200);
        decide(browser.prompt(telegramId, 1), telegramId);
        browser.post(CHECK, Map.of(), 403);
        browser.post(CHECK, Map.of(), 410);
        assertEquals(original, browser.session().path(PROFILE));
        assertTrue(identities.resolve(identity(telegramId), null).isEmpty());
    }

    @Test
    public void newTelegramUserCanRegisterWithoutUsernameAndOnlyApproveFromTheirOwnChat() throws Exception {
        var browser = new Browser();
        long telegramId = 9876543;
        String approve = browser.telegramButton(telegramId, 0);
        decide(approve, telegramId + 1);
        browser.post(CHECK, Map.of(), 202);
        decide(approve, telegramId);
        var other = new Browser();
        other.session();
        other.post(CHECK, Map.of(), 410);
        browser.post(CHECK, Map.of(), 200);
        assertEquals("REGISTER", browser.session().path(PENDING).path(STAGE).asString());
        browser.post(TELEGRAM_REGISTER, Map.of("surname", "Морозов", "name", NAME), 200);
        UUID id = UUID.fromString(browser.session().path(PROFILE).path(ID).asString());
        assertEquals(id, identities.resolve(identity(telegramId), null).orElseThrow());
        browser.post(CHECK, Map.of(), 410);
    }

    @Test
    public void telegramReturnsExistingPlayerWithoutDuplicatingOrOverwritingTheirProfile() throws Exception {
        long telegramId = 9876544;
        UUID id = identities.register(identity(telegramId), new UserDto(null, null, "Ольга", "Орлова", 3.5));
        var browser = new Browser();
        decide(browser.telegramButton(telegramId, 0), telegramId);
        browser.post(CHECK, Map.of(), 200);
        JsonNode profile = browser.session().path(PROFILE);
        assertEquals(id.toString(), profile.path(ID).asString());
        assertEquals(3.5, profile.path("sportCategory").asDouble());
        assertEquals("Ольга", profile.path("name").asString());
    }

    @Test
    public void deniedTelegramRequestCannotBeReused() throws Exception {
        var browser = new Browser();
        long telegramId = 9876545;
        decide(browser.telegramButton(telegramId, 1), telegramId);
        browser.post(CHECK, Map.of(), 403);
        browser.post(CHECK, Map.of(), 410);
        assertTrue(browser.session().path(PROFILE).isNull());
    }

    private static Map<String, String> credentials(String surname, String name, String password) {
        return Map.of("surname", surname, "name", name, "password", password);
    }

    private ExternalIdentity identity(long id) {
        return new ExternalIdentity(IdentityProvider.TELEGRAM, Long.toString(id));
    }

    private void decide(String data, long id) throws Exception {
        decide(data, id, null);
    }

    private void decide(String data, long id, String username) throws Exception {
        var message = new Message();
        message.setChat(new Chat(id, PRIVATE));
        var callback = new CallbackQuery();
        callback.setId("login");
        var from = new User(id, NAME, false);
        from.setUserName(username);
        callback.setFrom(from);
        callback.setMessage(message);
        callback.setData(data);
        var update = new Update();
        update.setCallbackQuery(callback);
        assertTrue(handler.canHandle(update));
        handler.handle(update, telegram);
    }

    private final class Browser {
        private final CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        private final String base = "http://127.0.0.1:" + port;
        private JsonNode session;

        private String telegramButton(long id, int index) throws Exception {
            session();
            post(TELEGRAM, Map.of(), 200);
            return prompt(id, index);
        }

        private void assertMethods(String surname, boolean password, boolean telegram) throws Exception {
            JsonNode result = json.readTree(post("/" + METHODS, Map.of("name", NAME, "surname", surname), 200));
            assertEquals(2, result.size());
            assertEquals(password, result.get(PASSWORD_KEY).asBoolean());
            assertEquals(telegram, result.get(TELEGRAM_KEY).asBoolean());
        }

        private String prompt(long id, int index) throws Exception {
            clearInvocations(telegram);
            JsonNode pending = session();
            String link = pending.path("telegramLink").asString();
            assertTrue(link.startsWith("https://t.me/BridgeTestBot?start=web_"));
            var message = new Message();
            message.setChat(new Chat(id, PRIVATE));
            message.setFrom(new User(id, NAME, false));
            message.setText("/start " + link.split("=", 2)[1]);
            var update = new Update();
            update.setMessage(message);
            assertTrue(handler.canHandle(update));
            handler.handle(update, telegram);
            ArgumentCaptor<SendMessage> sent = ArgumentCaptor.forClass(SendMessage.class);
            verify(telegram).execute(sent.capture());
            assertTrue(sent.getValue().getText().contains(pending.path(PENDING).path("comparison").asString()));
            InlineKeyboardMarkup buttons = (InlineKeyboardMarkup) sent.getValue().getReplyMarkup();
            return buttons.getKeyboard().getFirst().get(index).getCallbackData();
        }

        private HttpCookie device() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> DEVICE.equals(c.getName())).findFirst().orElseThrow();
        }

        private JsonNode session() throws Exception {
            HttpResponse<String> response = get(WebConfig.AUTH + "/session");
            assertEquals(200, response.statusCode());
            session = json.readTree(response.body());
            return session;
        }

        private HttpResponse<String> get(String path) throws Exception {
            return client.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(), HttpResponse.BodyHandlers.ofString());
        }

        private String post(String path, Map<String, String> data, int status) throws Exception {
            HttpResponse<String> response = request(path, data);
            assertEquals(status, response.statusCode(), path + " " + response.body());
            return response.body();
        }

        private HttpResponse<String> request(String path, Map<String, String> data) throws Exception {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + WebConfig.AUTH + path))
                    .header("Content-Type", "application/json");
            if (session != null) request.header(session.path("csrfHeader").asString(), session.path("csrfToken").asString());
            return client.send(request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)))
                    .build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
