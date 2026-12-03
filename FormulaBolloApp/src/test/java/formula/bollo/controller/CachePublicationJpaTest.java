package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import formula.bollo.config.CacheConfig;
import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.entity.Cache;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.StatisticsHeadToHeadDTO;
import formula.bollo.repository.CacheRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.PositionRepository;
import formula.bollo.service.CacheNotifier;
import formula.bollo.service.CacheService;
import formula.bollo.service.ResultService;
import formula.bollo.service.StatisticsService;
import formula.bollo.utils.Constants;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cache-publication;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CacheConfig.class, CacheController.class, CacheService.class, CacheNotifier.class,
        StatisticsController.class, CachePublicationJpaTest.Config.class})
@Isolated
class CachePublicationJpaTest {
    @TestConfiguration
    static class Config {
        @Bean CacheManager cacheManager() { return new CaffeineCacheManager(Constants.CACHE_STATS); }
        @Bean StatisticsService statisticsService() { return mock(StatisticsService.class); }
        @Bean StatisticsRequestValidator statisticsRequestValidator() {
            var validator = mock(StatisticsRequestValidator.class);
            when(validator.canonicalPair(anyInt(), anyString(), anyString()))
                    .thenAnswer(call -> List.of(call.getArgument(1), call.getArgument(2)));
            return validator;
        }
        @Bean CacheWebSocketHandler socket() { return mock(CacheWebSocketHandler.class); }
        @Bean ResultService resultService(RaceRepository races, DriverRepository drivers, PositionRepository positions) {
            return new ResultService(mock(ResultRepository.class), mock(SprintRepository.class),
                    mock(ResultMapper.class), mock(DriverMapper.class), races, drivers, positions);
        }
    }

    @Autowired CacheManager cacheManager;
    @Autowired CacheController cacheController;
    @Autowired CacheNotifier notifier;
    @Autowired CacheService cacheService;
    @Autowired CacheRepository versions;
    @Autowired CacheWebSocketHandler socket;
    @Autowired StatisticsController statistics;
    @Autowired StatisticsService source;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired ResultService results;

    @BeforeEach
    void seed() {
        source = org.springframework.test.util.AopTestUtils.getTargetObject(source);
        reset(source, socket);
        cacheManager.getCache(Constants.CACHE_STATS).clear();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            versions.deleteAll();
            versions.saveAndFlush(new Cache("general_cache", 41));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nextReadRecomputesWhenPublishCommitsDuringASynchronizedLoad(boolean publication) throws Exception {
        assertThat(cacheManager).isInstanceOf(TransactionAwareCacheManagerProxy.class);
        assertThat(cacheManager.getCache(Constants.CACHE_STATS).getNativeCache())
                .isInstanceOf(com.github.benmanes.caffeine.cache.Cache.class);
        assertThat(AopUtils.isAopProxy(statistics)).isFalse();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var calls = new AtomicInteger();
        var oldData = duel("Luma", "Neri", 10);
        var newData = duel("Luma", "Neri", 20);
        when(source.getHeadToHead(3, "Luma", "Neri")).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS), "Reader was not released");
                return oldData;
            }
            return newData;
        });

        try (var executor = Executors.newFixedThreadPool(2)) {
            var reader = executor.submit(() -> statistics.getHeadToHead(3, "Luma", "Neri"));
            try {
                assertTrue(entered.await(5, TimeUnit.SECONDS), "Cache loader did not start");
                var writer = executor.submit(() -> new TransactionTemplate(transactionManager)
                        .executeWithoutResult(status -> {
                            if (publication) notifier.publish();
                            else results.deleteResults(123);
                        }));
                writer.get(5, TimeUnit.SECONDS); // Includes after-commit cache eviction.
                assertThat(cacheService.getCurrentVersion()).isEqualTo(publication ? 42 : 41);
            } finally {
                release.countDown();
            }
            assertThat(reader.get(5, TimeUnit.SECONDS).getPointsA()).isEqualTo(10);
        }

        assertThat(statistics.getHeadToHead(3, "Luma", "Neri").getPointsA())
                .as("Next read after publication must recompute the new points").isEqualTo(20);
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void resultEvictionsChangeGenerationOnlyAfterCommitAndNotOnRollback() {
        var oldData = duel("Luma", "Neri", 10);
        var newData = duel("Luma", "Neri", 20);
        when(source.getHeadToHead(3, "Luma", "Neri")).thenReturn(oldData, newData);
        assertThat(statistics.getHeadToHead(3, "Luma", "Neri")).isSameAs(oldData);
        var transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(status -> {
            results.deleteResults(123);
            assertThat(statistics.getHeadToHead(3, "Luma", "Neri")).isSameAs(oldData);
            status.setRollbackOnly();
        });
        assertThat(statistics.getHeadToHead(3, "Luma", "Neri")).isSameAs(oldData);
        verify(source, times(1)).getHeadToHead(3, "Luma", "Neri");
        transaction.executeWithoutResult(status -> {
            results.deleteResults(123);
            assertThat(statistics.getHeadToHead(3, "Luma", "Neri")).isSameAs(oldData);
        });
        assertThat(statistics.getHeadToHead(3, "Luma", "Neri")).isSameAs(newData);
        verify(source, times(2)).getHeadToHead(3, "Luma", "Neri");
    }

    @Test
    void headToHeadSeparatesPairsWhoseColonDelimitedKeysCollide() {
        when(source.getHeadToHead(3, "Luma:Neri", "Vela"))
                .thenReturn(duel("Luma:Neri", "Vela", 10));
        when(source.getHeadToHead(3, "Luma", "Neri:Vela"))
                .thenReturn(duel("Luma", "Neri:Vela", 20));

        assertThat(statistics.getHeadToHead(3, "Luma:Neri", "Vela").getPointsA()).isEqualTo(10);
        var second = statistics.getHeadToHead(3, "Luma", "Neri:Vela");

        assertAll(
                () -> assertThat(second.getA()).isEqualTo("Luma"),
                () -> assertThat(second.getB()).isEqualTo("Neri:Vela"),
                () -> assertThat(second.getPointsA()).isEqualTo(20));
    }

    @Test
    void updateCacheNotifiesOnlyAfterVersionCommitAndStatsEviction() {
        assertThat(AopUtils.isAopProxy(cacheController)).isTrue();
        cacheManager.getCache(Constants.CACHE_STATS).put("published-stats", "previous statistics");
        var notified = new AtomicBoolean();
        var committedVersionAtNotification = new AtomicInteger(-1);
        var statsGoneAtNotification = new AtomicBoolean();
        doAnswer(invocation -> {
            var separateTransaction = new TransactionTemplate(transactionManager);
            separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            committedVersionAtNotification.set(separateTransaction.execute(status -> cacheService.getCurrentVersion()));
            statsGoneAtNotification.set(cacheManager.getCache(Constants.CACHE_STATS).get("published-stats") == null);
            notified.set(true);
            return null;
        }).when(socket).checkAndNotify();

        var response = cacheController.updateCache();

        assertAll(
                () -> assertThat(response.getStatusCode().value()).isEqualTo(200),
                () -> assertThat(notified.get()).as("Publication must notify clients").isTrue(),
                () -> assertThat(committedVersionAtNotification.get())
                        .as("Version visible on a separate connection at notification").isEqualTo(42),
                () -> assertThat(statsGoneAtNotification.get())
                        .as("Previously cached stats must be gone before notification").isTrue(),
                () -> assertThat(cacheService.getCurrentVersion()).isEqualTo(42));
    }

    @Test
    void transactionalPublicationNotifiesAfterCommitWithThePersistedVersion() {
        var observedVersion = new AtomicInteger(-1);
        doAnswer(invocation -> {
            var separateTransaction = new TransactionTemplate(transactionManager);
            separateTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            observedVersion.set(separateTransaction.execute(status -> cacheService.getCurrentVersion()));
            return null;
        }).when(socket).checkAndNotify();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            notifier.publish();
            assertThat(cacheService.getCurrentVersion()).isEqualTo(42);
            verifyNoInteractions(socket);
        });

        verify(socket).checkAndNotify();
        assertThat(observedVersion.get()).as("Committed version visible on a separate connection").isEqualTo(42);
    }

    @Test
    void rolledBackPublicationDoesNotNotifyOrPersistTheVersion() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            notifier.publish();
            assertThat(cacheService.getCurrentVersion()).isEqualTo(42);
            status.setRollbackOnly();
        });

        assertThat(cacheService.getCurrentVersion()).isEqualTo(41);
        verifyNoInteractions(socket);
    }

    private StatisticsHeadToHeadDTO duel(String a, String b, int pointsA) {
        return new StatisticsHeadToHeadDTO(3, a, b, 0, 0, 0, 0, pointsA, 0, List.of());
    }
}
