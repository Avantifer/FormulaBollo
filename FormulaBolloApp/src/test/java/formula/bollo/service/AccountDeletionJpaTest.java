package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.mapstruct.factory.Mappers;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import formula.bollo.config.*;
import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.controller.AccountController;
import formula.bollo.controller.FantasyController;
import formula.bollo.controller.StatisticsRequestValidator;
import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-deletion;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect", "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never", "jwt.secret=0123456789012345678901234567890123456789012345678901234567890123"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({RaceService.class, AccountService.class, AccountController.class, JwtConfig.class, FantasyClasificationService.class, FantasyPriceService.class, FantasyElectionService.class, FantasyController.class,
        StatisticsRequestValidator.class, CacheService.class, CacheNotifier.class, CacheConfig.class, AccountDeletionJpaTest.Config.class})
@Isolated
class AccountDeletionJpaTest {
    @TestConfiguration
    static class Config {
        @Bean RaceMapper raceMapper() { return Mappers.getMapper(RaceMapper.class); }
        @Bean SeasonMapper seasonMapper() { return Mappers.getMapper(SeasonMapper.class); }
        @Bean Clock clock() { return Clock.fixed(Instant.parse("2026-12-01T12:00:00Z"), ZoneOffset.UTC); }
        @Bean PasswordEncoder encoder() { return SecurityConfigurer.passwordEncoder(); }
        @Bean Executor recoveryMailExecutor() { return Runnable::run; }
        @Bean EmailService emailService() { return mock(EmailService.class); }
        @Bean CacheManager cacheManager() { return new CaffeineCacheManager(Constants.CACHE_STATS); }
        @Bean CacheWebSocketHandler socket() { return mock(CacheWebSocketHandler.class); }
        @Bean AccountMapper accounts() { return Mappers.getMapper(AccountMapper.class); }
        @Bean FantasyElectionMapper elections() { return Mappers.getMapper(FantasyElectionMapper.class); }
        @Bean FantasyPriceMapper prices() { return Mappers.getMapper(FantasyPriceMapper.class); }
        @Bean FantasyPointsMapper points() { return Mappers.getMapper(FantasyPointsMapper.class); }
        @Bean DriverMapper drivers() { return Mappers.getMapper(DriverMapper.class); }
        @Bean TeamMapper teams() { return Mappers.getMapper(TeamMapper.class); }
    }

    @Autowired EntityManager em;
    @Autowired AccountRepository accounts;
    @Autowired FantasyElectionRepository elections;
    @Autowired FantasyPointsDriverRepository points;
    @Autowired AccountController controller;
    @Autowired FantasyController fantasy;
    @Autowired AccountService service;
    @Autowired CacheService cache;
    @Autowired CacheManager cacheManager;
    @Autowired CacheWebSocketHandler socket;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PasswordEncoder encoder;
    MockMvc mvc;
    Long accountId;
    Long raceId;

    @BeforeEach
    void seed() {
        reset(socket);
        cacheManager.getCache(Constants.CACHE_STATS).clear();
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (String entity : new String[] {"FantasyElection", "FantasyPointsDriver", "Account", "Race", "Driver", "Team", "Season", "Cache"}) {
                em.createQuery("DELETE FROM " + entity).executeUpdate();
            }
            em.persist(new Cache("general_cache", 41));
            Account account = persist(new Account(null, "NombrePrivado", encoder.encode("old-password"), 0,
                    "privado@example.test", true, null, 0, 0));
            accountId = account.getId();
            Season season = persist(new Season(null, "Season", 3, 2026));
            Team first = persist(new Team(null, "First", "", "", season));
            Team second = persist(new Team(null, "Second", "", "", season));
            Driver one = persist(new Driver(null, "One", 1, "", season, first));
            Driver two = persist(new Driver(null, "Two", 2, "", season, first));
            Driver three = persist(new Driver(null, "Three", 3, "", season, second));
            Race race = persist(new Race(null, "GP", "", "", LocalDateTime.of(2026, 1, 1, 12, 0), season, 1));
            raceId = race.getId();
            em.persist(new FantasyElection(null, account, one, two, three, first, second, race));
            em.persist(new FantasyPointsDriver(null, one, race, 11));
        });
    }

    @Test
    void deletionHidesCachedPlayerKeepsElectionsAndPointsAndFreesOriginalIdentity() throws Exception {
        assertThat(fantasy.getFantasyClasification(3).getEntries()).singleElement()
                .satisfies(entry -> assertThat(entry.getAccount().getUsername()).isEqualTo("NombrePrivado"));
        Logger logger = (Logger) LoggerFactory.getLogger(AccountService.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            deleteAccount();
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
        assertThat(fantasy.getFantasyClasification(3).getEntries()).isEmpty();
        assertThat(cache.getCurrentVersion()).isEqualTo(42);
        verify(socket).checkAndNotify();
        assertThat(elections.count()).isEqualTo(1);
        assertThat(points.count()).isEqualTo(1);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            assertThat(elections.findByUserIdAndRaceId(accountId.intValue(), raceId.intValue())).isPresent();
            assertThat(points.findByRaceId(raceId.intValue())).singleElement()
                    .satisfies(point -> assertThat(point.getPoints()).isEqualTo(11));
        });
        Account deleted = accounts.findById(accountId).orElseThrow();
        assertThat(deleted.getUsername()).isEqualTo("~" + accountId);
        assertThat(deleted.getEmail()).isEqualTo("~" + accountId + "@deleted_account.invalid");
        assertThat(deleted.getDeletedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 0));
        assertThat(deleted.isEmailConfirmed()).isFalse();
        assertThat(encoder.matches("old-password", deleted.getPassword())).isFalse();
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.INFO);
            assertThat(event.getFormattedMessage()).isEqualTo("Cuenta eliminada: id=" + accountId);
        });
        mvc.perform(delete("/account/me").principal(() -> deleted.getUsername())
                .requestAttr(JwtRequestFilter.TOKEN_PURPOSE, "session").contentType("application/json")
                .content("{\"currentPassword\":\"old-password\"}"))
                .andExpect(status().isOk());
        assertThat(accounts.findById(accountId).orElseThrow()).isEqualTo(deleted);
        assertThat(cache.getCurrentVersion()).isEqualTo(42);
        assertThat(service.register(new AccountDTO(null, "NombrePrivado", "new-password", 0, "privado@example.test", 0), "192.0.2.1")
                .getStatusCode().value()).isEqualTo(200);
        assertThat(accounts.findByUsername("NombrePrivado")).singleElement()
                .satisfies(account -> assertThat(account.getId()).isNotEqualTo(accountId));
        assertThat(service.register(new AccountDTO(null, "~" + accountId, "new-password", 0, "other@example.test", 0), "192.0.2.1")
                .getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void rollbackKeepsIdentityClassificationAndCacheVersion() {
        assertThat(fantasy.getFantasyClasification(3).getEntries()).hasSize(1);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            org.junit.jupiter.api.Assertions.assertDoesNotThrow(this::deleteAccount);
            status.setRollbackOnly();
        });
        assertThat(accounts.findById(accountId).orElseThrow().getUsername()).isEqualTo("NombrePrivado");
        assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNull();
        assertThat(cache.getCurrentVersion()).isEqualTo(41);
        assertThat(fantasy.getFantasyClasification(3).getEntries()).hasSize(1);
        verifyNoInteractions(socket);
    }

    @Test
    void notificationFailureIsLoggedWithoutFailingTheCommittedDeletion() throws Exception {
        var failure = new IllegalStateException("WebSocket notification unavailable");
        doThrow(failure).when(socket).checkAndNotify();
        Logger logger = (Logger) LoggerFactory.getLogger(CacheNotifier.class);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        try {
            deleteAccount();
            assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNotNull();
            assertThat(cache.getCurrentVersion()).isEqualTo(42);
            verify(socket).checkAndNotify();
            assertThat(logs.list).singleElement().satisfies(event -> {
                assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.ERROR);
                assertThat(event.getThrowableProxy().getClassName()).isEqualTo(IllegalStateException.class.getName());
                assertThat(event.getThrowableProxy().getMessage()).isEqualTo(failure.getMessage());
            });
        } finally {
            logger.detachAppender(logs);
            logs.stop();
        }
    }

    @Test
    void deletionWithoutElectionsDoesNotPublishCacheVersion() throws Exception {
        elections.deleteAll();
        deleteAccount();
        assertThat(cache.getCurrentVersion()).isEqualTo(41);
        verifyNoInteractions(socket);
        assertThat(accounts.findById(accountId).orElseThrow().getDeletedAt()).isNotNull();
    }

    private void deleteAccount() throws Exception {
        mvc.perform(delete("/account/me").principal(() -> "NombrePrivado")
                .requestAttr(JwtRequestFilter.TOKEN_PURPOSE, "session").contentType("application/json")
                .content("{\"currentPassword\":\"old-password\"}"))
                .andExpect(status().isOk());
    }

    private <T> T persist(T value) { em.persist(value); return value; }
}
