package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import formula.bollo.config.CacheConfig;
import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.StatisticsHeadToHeadDTO;
import formula.bollo.model.StatisticsOverviewDTO;
import formula.bollo.service.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:statistics-transactions;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "spring.jpa.open-in-view=false"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Execution(ExecutionMode.SAME_THREAD)
@Import({StatisticsController.class, StatisticsRequestValidator.class, StatisticsService.class,
        DriverService.class, TeamService.class, ResultService.class, CacheConfig.class,
        CacheService.class, CacheNotifier.class, StatisticsTransactionsJpaTest.Config.class})
class StatisticsTransactionsJpaTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired StatisticsController controller;
    @Autowired CacheManager caches;
    @Autowired CacheNotifier notifier;
    @MockitoSpyBean StatisticsRequestValidator validator;
    @MockitoSpyBean StatisticsService service;

    @BeforeEach
    void seedCommittedData() {
        caches.getCache(Constants.CACHE_STATS).clear();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            Season season = persist(new Season(null, "Season", 2, 2026));
            Team team = persist(new Team(null, "Bollo", null, null, season));
            Driver ana = persist(new Driver(null, "Ana", 1, null, season, team));
            Driver bea = persist(new Driver(null, "Bea", 2, null, season, team));
            Race race = persist(new Race(null, "GP", "flag.png", "circuit.png",
                    LocalDateTime.of(2026, 3, 1, 12, 0), season, 1));
            Position first = persist(new Position(null, 1, 25));
            persist(new Result(null, race, ana, first, 0, 0));
            persist(new Result(null, race, bea, null, 0, 0));
            persist(new Cache("general_cache", 41));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void publicationBetweenValidationAndServiceCachesFreshDataWithoutAnOuterTransaction(boolean headToHead) {
        // H2 defaults to READ_COMMITTED: check the transaction boundary explicitly instead
        // of relying on MariaDB's REPEATABLE_READ snapshot semantics.
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("Validation must run outside the statistics read transaction").isFalse();
            call.callRealMethod();
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                em.createQuery("update Position p set p.points = 30 where p.positionNumber = 1").executeUpdate();
                notifier.publish();
            });
            return null;
        }).when(validator).validateSeason(2);

        StatisticsService target = AopTestUtils.getUltimateTargetObject(service);
        var readInsideTransaction = (org.mockito.stubbing.Answer<Object>) call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("A cache miss must open the service transaction").isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            return call.callRealMethod();
        };
        if (headToHead) doAnswer(readInsideTransaction).when(target).getHeadToHead(2, "Ana", "Bea");
        else doAnswer(readInsideTransaction).when(target).getOverview(2);

        Object response = headToHead ? controller.getHeadToHead(2, " ana ", "BEA") : controller.getOverview(2);
        assertThat(points(response)).isEqualTo(30);
        // Read directly through the service so the second request does not publish again.
        Object next = headToHead ? service.getHeadToHead(2, "Ana", "Bea") : service.getOverview(2);
        assertThat(next).isSameAs(response);
        assertThat(points(next)).isEqualTo(30);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private int points(Object response) {
        if (response instanceof StatisticsHeadToHeadDTO duel) return duel.getPointsA();
        return ((StatisticsOverviewDTO) response).getDrivers().stream()
                .filter(row -> row.getDriver().getName().equals("Ana")).findFirst().orElseThrow().getTotalPoints();
    }

    @AfterEach
    void cleanUp() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (String entity : List.of("Result", "Position", "Race", "Driver", "Team", "Season", "Cache")) {
                em.createQuery("delete from " + entity).executeUpdate();
            }
        });
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }

    @TestConfiguration
    static class Config {
        @Bean CacheManager cacheManager() { return new CaffeineCacheManager(Constants.CACHE_STATS); }
        @Bean CacheWebSocketHandler socket() { return mock(CacheWebSocketHandler.class); }
        @Bean DriverMapper driverMapper() { return Mappers.getMapper(DriverMapper.class); }
        @Bean TeamMapper teamMapper() { return Mappers.getMapper(TeamMapper.class); }
        @Bean ResultMapper resultMapper() { return Mappers.getMapper(ResultMapper.class); }
    }
}
