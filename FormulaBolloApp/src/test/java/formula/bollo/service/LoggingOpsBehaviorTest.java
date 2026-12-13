package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import formula.bollo.config.JwtConfig;
import formula.bollo.config.WebSocketConfig;
import formula.bollo.controller.AccountController;
import formula.bollo.controller.SprintController;
import formula.bollo.entity.Account;
import formula.bollo.mapper.SprintMapper;
import formula.bollo.mapper.SeasonMapper;
import formula.bollo.mapper.RaceMapper;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.*;
import formula.bollo.repository.*;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.WebSocketSession;

// This test captures shared application logging state.
@Isolated
class LoggingOpsBehaviorTest {
    private static final String IP = "192.0.2.42";
    private static final String USERNAME = "fernando-private";
    private static final String PASSWORD = "private-password-987";
    private static final String EMAIL = "private-recipient@example.com";
    private static final String TOKEN = "private-recovery-token-456";
    private static final String FRONTEND = "https://recovery.example.test/";
    private static final String LINK = FRONTEND + "fantasy/recoverPassword/" + TOKEN;

    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private Logger logger;
    private Level previousLevel;
    private boolean previousAdditivity;

    @BeforeEach
    void captureApplicationLogsWithoutFileAppenders() {
        logger = (Logger) LoggerFactory.getLogger("formula.bollo");
        previousLevel = logger.getLevel();
        previousAdditivity = logger.isAdditive();
        logger.setLevel(Level.INFO);
        logger.setAdditive(false);
        events.setContext(logger.getLoggerContext());
        events.start();
        logger.addAppender(events);
    }

    @AfterEach
    void restoreLogging() {
        logger.detachAppender(events);
        logger.setLevel(previousLevel);
        logger.setAdditive(previousAdditivity);
        events.stop();
    }

    @Test
    void passwordChangeRequestDoesNotExposePasswordInToString() {
        var request = new AccountController.PasswordChangeRequest(PASSWORD, "current-secret");
        assertFalse(request.toString().contains(PASSWORD), request.toString());
        assertFalse(request.toString().contains("current-secret"), request.toString());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recoveryMailFailureLogsSanitizedRootCauseAndAccountIdWithUnchangedResponse(boolean unexpectedFailure) throws Exception {
        AccountRepository repository = mock(AccountRepository.class);
        AccountMapper mapper = mock(AccountMapper.class);
        JwtConfig jwt = mock(JwtConfig.class);
        JavaMailSender sender = mock(JavaMailSender.class);
        EmailService emailService = new EmailService(sender);
        ReflectionTestUtils.setField(emailService, "emailFrom", "sender@example.test");
        AccountService service = new AccountService(repository, mapper, jwt, emailService, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        ReflectionTestUtils.setField(service, "frontendUrl", FRONTEND);
        Account account = new Account(7341L, USERNAME, PASSWORD, 0, EMAIL, true, null, 0, 0);
        AccountDTO dto = new AccountDTO(7341L, USERNAME, PASSWORD, 0, EMAIL, 0);
        when(repository.findByEmail(EMAIL)).thenReturn(List.of(account));
        when(mapper.accountToAccountDTO(account)).thenReturn(dto);
        when(jwt.generateRecoveryToken(dto)).thenReturn(TOKEN);
        when(sender.createMimeMessage()).thenAnswer(ignored -> new MimeMessage(Session.getInstance(new Properties())));
        AccountController controller = new AccountController(service);

        ResponseEntity<String> success = controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request());
        events.list.clear();
        IOException cause = new IOException("SMTP delivery rejected for " + EMAIL + " at " + LINK
                + " token=" + TOKEN + " sender=other-private@example.test\r\nforged line");
        RuntimeException failure = unexpectedFailure ? new IllegalStateException("Cannot send to " + EMAIL, cause)
                : new MailSendException("Cannot send to " + EMAIL, cause);
        doThrow(failure).when(sender).send(any(MimeMessage.class));

        ResponseEntity<String> failed = controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request());

        var sent = org.mockito.ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender, times(2)).send(sent.capture());
        assertTrue(sent.getValue().getContent().toString().contains(LINK));
        String logs = renderedLogs();
        assertAll(
                () -> assertEquals(200, success.getStatusCode().value()),
                () -> assertEquals(success, failed, "Mail failure must be indistinguishable from success"),
                () -> assertTrue(logs.contains("IOException"), logs),
                () -> assertTrue(logs.contains("SMTP delivery rejected"), logs),
                () -> assertTrue(logs.contains("7341"), logs),
                () -> assertFalse(logs.contains(EMAIL), logs),
                () -> assertFalse(logs.contains(TOKEN), logs),
                () -> assertFalse(logs.contains("other-private@example.test"), logs),
                () -> assertTrue(events.list.stream().noneMatch(event ->
                        event.getFormattedMessage().matches("(?s).*[\\r\\n].*")), logs),
                () -> assertFalse(logs.contains(FRONTEND), logs),
                () -> assertFalse(logs.contains(LINK), logs));
    }

    @Test
    void failedLoginWarnsWithIpAndMaskedUsername() {
        AccountController controller = accountController();
        assertEquals(401, controller.login(credentials(), request()).getStatusCode().value());
        assertLoginWarning();
    }

    @Test
    void blockedLoginEmitsItsOwnWarningWithIpAndMaskedUsername() {
        AccountController controller = accountController();
        assertEquals(401, controller.login(credentials(), request()).getStatusCode().value());
        events.list.clear(); // A warning from the failed authentication cannot satisfy this assertion.
        assertEquals(429, controller.login(credentials(), request()).getStatusCode().value());
        assertLoginWarning();
    }

    @Test
    void loginWarningsCannotForgeLogLines() {
        AccountController controller = accountController();
        AccountDTO input = credentials();
        input.setUsername("\r\nprivate-name");
        var request = request();
        request.setRemoteAddr(IP + "\r\n\u0085\u2028\u2029forged line");

        assertEquals(401, controller.login(input, request).getStatusCode().value());
        assertEquals(429, controller.login(input, request).getStatusCode().value());

        var warnings = events.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        assertEquals(2, warnings.size());
        assertTrue(warnings.stream().allMatch(event -> event.getFormattedMessage().contains(IP)
                && event.getFormattedMessage().contains("***")
                && !event.getFormattedMessage().matches("(?s).*[\\p{Cc}\\p{Zl}\\p{Zp}].*")));
        assertFalse(renderedLogs().contains("private-name"));
    }

    @Test
    void blockedRecoveryWarnsWithIpWithoutEmail() {
        AccountController controller = accountController();
        assertEquals(200, controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request()).getStatusCode().value());
        events.list.clear();
        assertEquals(429, controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request()).getStatusCode().value());
        assertAll(
                () -> assertEquals(1, events.list.stream().filter(event -> event.getLevel() == Level.WARN).count()),
                () -> assertTrue(events.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains(IP)), renderedLogs()),
                () -> assertFalse(renderedLogs().contains(EMAIL), renderedLogs()));
    }

    @Test
    void blockedRecoveryWarningCannotForgeLogLines() {
        AccountController controller = accountController();
        var request = request();
        request.setRemoteAddr(IP + "\r\n\u0085\u2028\u2029forged line");
        assertEquals(200, controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request).getStatusCode().value());
        events.list.clear();

        assertEquals(429, controller.recoverPassword(new AccountController.RecoveryRequest(EMAIL), request).getStatusCode().value());

        var warnings = events.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        assertEquals(1, warnings.size());
        assertFalse(warnings.getFirst().getFormattedMessage().matches("(?s).*[\\p{Cc}\\p{Zl}\\p{Zp}].*"));
        assertFalse(renderedLogs().contains(EMAIL));
    }

    @Test
    void missingSeasonThrowsBadRequestMentioningItsNumber() {
        SeasonRepository seasons = mock(SeasonRepository.class);
        RaceRepository races = mock(RaceRepository.class);
        RaceMapper mapper = mock(RaceMapper.class);
        RaceService service = new RaceService(seasons, races, mock(SeasonMapper.class), mapper);
        RaceDTO race = new RaceDTO();
        race.setName("Test race");
        race.setDateStart(java.time.LocalDateTime.of(2042, 1, 1, 12, 0));
        race.setFlagImage("");
        race.setCircuitImage("");
        race.setSeason(new SeasonDTO(1L, "Missing", 2042, "2042"));
        when(seasons.findByNumber(2042)).thenReturn(null);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.saveRace(race));

        assertAll(
                () -> assertEquals(400, error.getStatusCode().value()),
                () -> assertNotNull(error.getReason()),
                () -> assertTrue(String.valueOf(error.getReason()).contains("2042")));
        verifyNoInteractions(races, mapper);
    }

    @Test
    void webSocketTransportErrorCarriesThrowableEvenWithoutMessage() throws Exception {
        CacheService cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new WebSocketConfig.CacheWebSocketHandler(cache);
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("transport-session");
        RuntimeException failure = new IllegalStateException();

        handler.handleTransportError(session, failure);

        assertTrue(events.list.stream().anyMatch(event -> event.getLevel() == Level.ERROR
                && event.getThrowableProxy() != null
                && event.getThrowableProxy().getClassName().equals(IllegalStateException.class.getName())
                && event.getThrowableProxy().getMessage() == null
                && java.util.Arrays.equals(failure.getStackTrace(),
                        java.util.Arrays.stream(event.getThrowableProxy().getStackTraceElementProxyArray())
                                .map(ch.qos.logback.classic.spi.StackTraceElementProxy::getStackTraceElement)
                                .toArray(StackTraceElement[]::new))), renderedLogs());
    }

    @Test
    void clientDisconnectLogsDebugOnlyOnceWhileSessionIsTracked() throws Exception {
        logger.setLevel(Level.DEBUG);
        CacheService cache = mock(CacheService.class);
        when(cache.getCurrentVersion()).thenReturn(1);
        var handler = new WebSocketConfig.CacheWebSocketHandler(cache, Runnable::run,
                java.time.Clock.systemUTC(), 20);
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("transport-session");
        when(session.isOpen()).thenReturn(true);
        handler.afterConnectionEstablished(session);
        events.list.clear();

        handler.handleTransportError(session, new IOException());
        handler.handleTransportError(session, new IOException());

        assertEquals(1, events.list.size(), renderedLogs());
        assertEquals(Level.DEBUG, events.list.getFirst().getLevel());
        assertNull(events.list.getFirst().getThrowableProxy());
        verify(session, times(1)).close(any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closeLogsSummaryOnlyAfterCommit(boolean rollback) {
        var service = closeService(200);
        closeTransaction().executeWithoutResult(status -> {
            assertEquals(200, service.closeRace(closeRequest(), "version").getStatusCode().value());
            assertTrue(events.list.isEmpty(), "No close log before commit");
            if (rollback) status.setRollbackOnly();
        });
        if (rollback) {
            assertTrue(events.list.isEmpty(), renderedLogs());
        } else {
            assertEquals(1, events.list.size(), renderedLogs());
            assertEquals(Level.INFO, events.list.getFirst().getLevel());
            assertBatchSummary("ResultDTO", "8601", "8602");
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 409, 500})
    void failedCloseDoesNotLogSuccess(int status) {
        var service = closeService(status);
        var error = assertThrows(ResponseStatusException.class, () -> closeTransaction().executeWithoutResult(
                transaction -> service.closeRace(closeRequest(), "version")));
        assertEquals(status, error.getStatusCode().value());
        assertTrue(events.list.isEmpty(), renderedLogs());
    }

    private org.springframework.transaction.support.TransactionTemplate closeTransaction() {
        return new org.springframework.transaction.support.TransactionTemplate(
                new org.springframework.transaction.support.AbstractPlatformTransactionManager() {
                    @Override
                    protected Object doGetTransaction() { return new Object(); }
                    @Override
                    protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
                    @Override
                    protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
                    @Override
                    protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
                });
    }

    @Test
    void closingWithoutFantasyWarnsWithRaceAndMissingDriverIdsOnly() {
        var service = closeService(200);
        var prices = (FantasyPriceService) ReflectionTestUtils.getField(service, "fantasyPriceService");
        var driver = new formula.bollo.entity.Driver();
        driver.setId(8601L);
        driver.setName(USERNAME);
        when(prices.missingDriverPrices(eq(7341), anyMap())).thenReturn(List.of(driver));

        closeTransaction().executeWithoutResult(tx ->
                assertEquals(200, service.closeRace(closeRequest(), "version").getStatusCode().value()));

        var warnings = events.list.stream().filter(event -> event.getLevel() == Level.WARN).toList();
        assertEquals(1, warnings.size(), renderedLogs());
        assertEquals("Fantasy no calculado: raceId=7341, driverIds=[8601]", warnings.getFirst().getFormattedMessage());
        assertFalse(renderedLogs().contains(USERNAME), renderedLogs());
        verify(prices, never()).saveDriverTeamPrices(eq(7341), anyMap());
    }

    private RaceCloseDTO closeRequest() {
        RaceDTO race = race();
        var season = new SeasonDTO(1L, "Season", 1, "2042");
        race.setSeason(season);
        DriverDTO first = driver();
        first.setId(1L);
        first.setSeason(season);
        DriverDTO second = driver();
        second.setId(2L);
        second.setSeason(season);
        return new RaceCloseDTO(race, List.of(new ResultDTO(8601L, race, first, null, 0, 0),
                new ResultDTO(8602L, race, second, null, 0, 0)));
    }

    private RaceCloseService closeService(int priceStatus) {
        var results = mock(ResultService.class);
        var races = mock(RaceService.class);
        var points = mock(FantasyPointsService.class);
        var prices = mock(FantasyPriceService.class);
        var entityManager = mock(jakarta.persistence.EntityManager.class);
        var storedRace = new formula.bollo.entity.Race();
        storedRace.setSeason(new formula.bollo.entity.Season(1L, "Season", 1, 2042));
        when(entityManager.find(formula.bollo.entity.Race.class, 7341L)).thenReturn(storedRace);
        when(results.saveResults(any())).thenReturn(ResponseEntity.ok("saved"));
        when(races.saveRace(any())).thenReturn(ResponseEntity.ok("saved"));
        when(points.saveDriverTeamPoints(eq(7341), anyMap())).thenReturn(ResponseEntity.ok("saved"));
        when(prices.saveDriverTeamPrices(eq(7341), anyMap())).thenReturn(ResponseEntity.status(priceStatus).body("prices"));
        return new RaceCloseService(results, races, points, prices, entityManager, mock(ResultsVersionService.class), false);
    }

    @Test
    void saveSprintsLogsRaceAndItemCountWithoutDtoContents() {
        RaceDTO race = race();
        DriverDTO driver = driver();
        List<SprintDTO> input = List.of(new SprintDTO(8601L, race, driver, null),
                new SprintDTO(8602L, race, driver, null));
        SprintService service = mock(SprintService.class);
        when(service.saveSprints(input, null)).thenReturn(ResponseEntity.ok("saved"));
        var controller = new SprintController(mock(SprintRepository.class), mock(SprintMapper.class), service);

        assertEquals(200, controller.saveSprintsCircuit(input, null).getStatusCode().value());
        verify(service).saveSprints(input, null);
        assertBatchSummary("SprintDTO", "8601", "8602");
    }

    @Test
    void incompleteSprintBatchesReachServiceWithoutLoggingFailures() {
        SprintService service = mock(SprintService.class);
        var controller = new SprintController(mock(SprintRepository.class), mock(SprintMapper.class), service);
        List<SprintDTO> incomplete = java.util.Arrays.asList(null, new SprintDTO(),
                new SprintDTO(null, new RaceDTO(), null, null));

        assertDoesNotThrow(() -> controller.saveSprintsCircuit(null, null));
        assertDoesNotThrow(() -> controller.saveSprintsCircuit(List.of(), null));
        assertDoesNotThrow(() -> controller.saveSprintsCircuit(incomplete, null));

        verify(service).saveSprints(null, null);
        verify(service).saveSprints(List.of(), null);
        verify(service).saveSprints(incomplete, null);
        assertFalse(renderedLogs().contains("SprintDTO"));
    }

    private AccountController accountController() {
        AccountRepository repository = mock(AccountRepository.class);
        AccountMapper mapper = mock(AccountMapper.class);
        AccountService service = new AccountService(repository, mapper, mock(JwtConfig.class), mock(EmailService.class), Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        service.configureAttemptLimits("PT15M", 1, 30, 1, 20, 10, 50, 10);
        return new AccountController(service);
    }

    private AccountDTO credentials() {
        return new AccountDTO(null, USERNAME, PASSWORD, 0, EMAIL, 0);
    }

    private MockHttpServletRequest request() {
        var request = new MockHttpServletRequest();
        request.setRemoteAddr(IP);
        return request;
    }

    private void assertLoginWarning() {
        String logs = renderedLogs();
        assertAll(
                () -> assertEquals(1, events.list.stream().filter(event -> event.getLevel() == Level.WARN).count(), logs),
                () -> assertTrue(events.list.stream().anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains(IP)
                        && event.getFormattedMessage().contains("fe***")), logs),
                () -> assertFalse(logs.contains(USERNAME), logs),
                () -> assertFalse(logs.contains(PASSWORD), logs));
    }

    private RaceDTO race() {
        RaceDTO race = new RaceDTO();
        race.setId(7341L);
        race.setName("private-race-details");
        return race;
    }

    private DriverDTO driver() {
        DriverDTO driver = new DriverDTO();
        driver.setName("private-driver-details");
        return driver;
    }

    private void assertBatchSummary(String dtoType, String firstId, String secondId) {
        String logs = renderedLogs();
        assertAll(
                () -> assertTrue(events.list.stream().anyMatch(event ->
                        event.getFormattedMessage().matches("(?s).*\\b7341\\b.*")
                                && event.getFormattedMessage().matches("(?s).*\\b2\\b.*")), logs),
                () -> assertFalse(logs.contains(dtoType), logs),
                () -> assertFalse(logs.contains("private-driver-details"), logs),
                () -> assertFalse(logs.contains("private-race-details"), logs),
                () -> assertFalse(logs.contains(firstId), logs),
                () -> assertFalse(logs.contains(secondId), logs));
    }

    private String renderedLogs() {
        return events.list.stream().map(event -> event.getFormattedMessage()
                + (event.getThrowableProxy() == null ? "" : ThrowableProxyUtil.asString(event.getThrowableProxy())))
                .collect(Collectors.joining("\n"));
    }
}
