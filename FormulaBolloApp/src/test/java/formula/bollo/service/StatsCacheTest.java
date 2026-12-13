package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;

import java.util.ArrayList;
import java.util.List;
import java.time.Clock;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.mapper.FantasyElectionMapper;
import formula.bollo.mapper.FantasyPointsMapper;
import formula.bollo.mapper.FantasyPriceMapper;
import formula.bollo.controller.FantasyController;
import formula.bollo.controller.ResultController;
import formula.bollo.controller.StatisticsController;
import formula.bollo.controller.StatisticsRequestValidator;
import formula.bollo.entity.Season;
import formula.bollo.entity.Driver;
import formula.bollo.entity.Position;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.entity.Team;
import formula.bollo.config.WebSocketConfig;
import formula.bollo.config.CacheConfig;
import formula.bollo.repository.CacheRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.SeasonRepository;
import formula.bollo.repository.TeamRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.PenaltyRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.PositionRepository;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.utils.Constants;

/**
 * Comprueba con el proxy de caché real de Spring que las estadísticas se sirven de la caché
 * y que escribir resultados la invalida (si no, la web enseñaría datos antiguos).
 */
@SpringJUnitConfig(StatsCacheTest.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
class StatsCacheTest {

    @Configuration
    @Import(CacheConfig.class)
    @EnableTransactionManagement
    static class Config {
        @Bean
        PlatformTransactionManager transactionManager() {
            var transactions = mock(PlatformTransactionManager.class);
            when(transactions.getTransaction(any(TransactionDefinition.class)))
                    .thenAnswer(call -> new SimpleTransactionStatus());
            return transactions;
        }

        @Bean
        CacheManager cacheManager() {
            return new CaffeineCacheManager(Constants.CACHE_STATS);
        }

        @Bean
        ResultRepository resultRepository() {
            return mock(ResultRepository.class);
        }

        @Bean
        SprintRepository sprintRepository() {
            return mock(SprintRepository.class);
        }

        @Bean
        ResultService resultService(ResultRepository results, SprintRepository sprints,
                RaceRepository races, DriverRepository drivers, PositionRepository positions) {
            return new ResultService(results, sprints, mock(ResultMapper.class), Mappers.getMapper(DriverMapper.class),
                    races, drivers, positions);
        }

        @Bean
        ResultController resultController(ResultRepository results, ResultService service,
                SeasonRepository seasons, DriverRepository drivers) {
            return new ResultController(results, mock(ResultMapper.class), service,
                    new StatisticsRequestValidator(seasons, drivers), mock(RaceCloseService.class),
                    mock(ResultsVersionService.class));
        }

        @Bean
        PositionRepository positionRepository() {
            return mock(PositionRepository.class);
        }

        @Bean
        SynchronizedStats synchronizedStats() {
            return new SynchronizedStats();
        }

        @Bean
        StatisticsService statisticsService(ResultRepository results, SprintRepository sprints,
                DriverRepository drivers, RaceRepository races, PenaltyRepository penalties) {
            TeamService teams = mock(TeamService.class);
            when(teams.totalsByName(org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any())).thenReturn(
                    new TeamService.Totals(java.util.List.of(), java.util.Map.of()));
            return new StatisticsService(drivers,
                    mock(TeamRepository.class), races, results, sprints,
                    penalties, mock(DriverService.class), teams);
        }

        @Bean
        DriverRepository driverRepository() {
            return mock(DriverRepository.class);
        }

        @Bean
        PenaltyRepository penaltyRepository() {
            return mock(PenaltyRepository.class);
        }

        @Bean
        SeasonRepository seasonRepository() {
            var seasons = mock(SeasonRepository.class);
            when(seasons.findByNumber(anyInt())).thenReturn(new Season());
            return seasons;
        }

        @Bean
        StatisticsController statisticsController(StatisticsService service, SeasonRepository seasons) {
            var drivers = mock(DriverRepository.class);
            when(drivers.findCanonicalNames(anyInt(), anyString())).thenAnswer(call -> {
                        String name = call.getArgument(1);
                        if (name.equalsIgnoreCase("Ana")) return java.util.List.of("Ana");
                        if (name.equalsIgnoreCase("Bea")) return java.util.List.of("Bea");
                        return java.util.List.of();
                    });
            return new StatisticsController(service, new StatisticsRequestValidator(seasons, drivers));
        }

        @Bean
        CacheService cacheService() {
            return new CacheService(mock(CacheRepository.class));
        }

        @Bean
        RaceRepository raceRepository() {
            return mock(RaceRepository.class);
        }

        @Bean
        FantasyClasificationService fantasyClasificationService(RaceRepository races,
                FantasyElectionRepository elections, FantasyPointsDriverRepository driverPoints,
                FantasyPointsTeamRepository teamPoints) {
            return new FantasyClasificationService(races,
                    elections, driverPoints, teamPoints, mock(AccountMapper.class),
                    mock(DriverMapper.class), mock(TeamMapper.class));
        }

        @Bean
        FantasyElectionRepository fantasyElectionRepository() {
            return mock(FantasyElectionRepository.class);
        }

        @Bean
        FantasyPointsDriverRepository fantasyPointsDriverRepository() {
            return mock(FantasyPointsDriverRepository.class);
        }

        @Bean
        FantasyPointsTeamRepository fantasyPointsTeamRepository() {
            return mock(FantasyPointsTeamRepository.class);
        }

        @Bean
        FantasyController fantasyController(RaceRepository races, FantasyClasificationService clasificationService,
                SeasonRepository seasons, DriverRepository drivers) {
            FantasyPointsDriverRepository driverPoints = mock(FantasyPointsDriverRepository.class);
            FantasyPointsTeamRepository teamPoints = mock(FantasyPointsTeamRepository.class);
            FantasyPriceDriverRepository driverPrices = mock(FantasyPriceDriverRepository.class);
            FantasyPriceTeamRepository teamPrices = mock(FantasyPriceTeamRepository.class);
            FantasyPriceMapper priceMapper = mock(FantasyPriceMapper.class);
            AccountRepository accounts = mock(AccountRepository.class);
            FantasyElectionRepository elections = mock(FantasyElectionRepository.class);
            AccountMapper accountMapper = mock(AccountMapper.class);
            ResultRepository results = mock(ResultRepository.class);
            FantasyPriceService priceService = new FantasyPriceService(races, results,
                    driverPrices, teamPrices, driverPoints, teamPoints, priceMapper, mock(FantasyPointsMapper.class), mock(RaceService.class));
            FantasyElectionService electionService = new FantasyElectionService(accounts, races, elections,
                    driverPrices, teamPrices, mock(FantasyElectionMapper.class), accountMapper, Clock.systemUTC(), true);
            return new FantasyController(clasificationService, priceService, electionService,
                    new StatisticsRequestValidator(seasons, drivers));
        }

        @Bean
        CacheNotifier cacheNotifier(CacheService cacheService) {
            return new CacheNotifier(cacheService, mock(WebSocketConfig.CacheWebSocketHandler.class));
        }
    }

    static class SynchronizedStats {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch bodyEntered = new CountDownLatch(1);
        final CountDownLatch releaseBody = new CountDownLatch(1);

        @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
        public int load(String key) throws InterruptedException {
            calls.incrementAndGet();
            bodyEntered.countDown();
            if (!releaseBody.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release the cached computation");
            }
            return 42;
        }
    }

    @Autowired
    private ResultService resultService;

    @Autowired
    private ResultController resultController;

    @Autowired
    private ResultRepository resultRepository;

    @Autowired
    private SynchronizedStats synchronizedStats;

    @Autowired
    private StatisticsController statisticsController;

    @Autowired
    private SeasonRepository seasonRepository;

    @Autowired
    private CacheNotifier cacheNotifier;

    @Autowired
    private FantasyController fantasyController;

    @Autowired
    private RaceRepository raceRepository;

    @Autowired
    private DriverRepository driverRepository;

    @Autowired
    private PenaltyRepository penaltyRepository;

    @Autowired
    private SprintRepository sprintRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private FantasyElectionRepository fantasyElectionRepository;

    @Autowired
    private FantasyPointsDriverRepository fantasyPointsDriverRepository;

    @Autowired
    private FantasyPointsTeamRepository fantasyPointsTeamRepository;

    @Test
    void reorderedSpecificDriverIdsShareOneReadOnlyComputation() {
        cacheNotifier.publish();
        when(driverRepository.countByIdIn(java.util.List.of(1L, 2L))).thenReturn(2L);
        var controller = new formula.bollo.controller.ResultController(resultRepository, mock(ResultMapper.class),
                resultService, new StatisticsRequestValidator(seasonRepository, driverRepository), null,
                mock(ResultsVersionService.class));
        clearInvocations(transactionManager, resultRepository, sprintRepository);

        var first = controller.getTotalResultsSpecificPerDriver(51, java.util.List.of(2L, 1L));
        assertSame(first, controller.getTotalResultsSpecificPerDriver(51, java.util.List.of(1L, 2L)));
        verify(resultRepository).findBySeasonAndDrivers(51, java.util.List.of(1L, 2L));
        verify(sprintRepository).findBySeasonAndDrivers(51, java.util.List.of(1L, 2L));
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 999})
    void invalidFantasySeasonReturns400AndCachesNothing(int season) throws Exception {
        cacheNotifier.publish();
        when(seasonRepository.findByNumber(999)).thenReturn(null);
        clearInvocations(raceRepository);
        org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(fantasyController).build()
                .perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/fantasy/clasification")
                        .param("numberSeason", String.valueOf(season)))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isBadRequest());
        verifyNoInteractions(raceRepository);
        assertEquals(0, ((com.github.benmanes.caffeine.cache.Cache<?, ?>) cacheManager
                .getCache(Constants.CACHE_STATS).getNativeCache()).estimatedSize());
    }

    @Test
    void fantasySeasonZeroIsAcceptedAndCached() {
        cacheNotifier.publish();
        clearInvocations(raceRepository);
        var classification = fantasyController.getFantasyClasification(0);
        assertEquals(0, classification.getSeason());
        assertSame(classification, fantasyController.getFantasyClasification(0));
        verify(raceRepository).findBySeason(0);
    }

    @Test
    void recordsCacheMissStartsOneReadOnlyTransactionAndHitTouchesNoRepository() {
        cacheNotifier.publish();
        clearInvocations(transactionManager, resultRepository, raceRepository, driverRepository,
                penaltyRepository, sprintRepository);

        var records = statisticsController.getRecords();
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        verify(resultRepository).findForStatistics(0);

        clearInvocations(transactionManager, resultRepository, raceRepository, driverRepository,
                penaltyRepository, sprintRepository);
        assertSame(records, statisticsController.getRecords());
        verifyNoInteractions(transactionManager, resultRepository, raceRepository, driverRepository,
                penaltyRepository, sprintRepository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"overview", "headToHead"})
    void statisticsCacheMissStartsOneReadOnlyTransactionAndHitStartsNone(String endpoint) {
        cacheNotifier.publish();
        clearInvocations(transactionManager, resultRepository);

        java.util.function.Supplier<Object> read = endpoint.equals("overview")
                ? () -> statisticsController.getOverview(51)
                : () -> statisticsController.getHeadToHead(51, "Ana", "Bea");
        Object response = read.get();
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        if (endpoint.equals("overview")) verify(resultRepository).findForOverview(51);
        else verify(resultRepository).findForStatistics(51);

        clearInvocations(transactionManager, resultRepository);
        assertSame(response, read.get());
        verifyNoInteractions(transactionManager, resultRepository);
    }

    @Test
    void fantasyCacheMissStartsOneReadOnlyTransactionAndHitTouchesNoRepository() {
        cacheNotifier.publish();
        clearInvocations(transactionManager, raceRepository, fantasyElectionRepository,
                fantasyPointsDriverRepository, fantasyPointsTeamRepository);

        var classification = fantasyController.getFantasyClasification(51);
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        verify(raceRepository).findBySeason(51);

        clearInvocations(transactionManager, raceRepository, fantasyElectionRepository,
                fantasyPointsDriverRepository, fantasyPointsTeamRepository);
        assertSame(classification, fantasyController.getFantasyClasification(51));
        verifyNoInteractions(transactionManager, raceRepository, fantasyElectionRepository,
                fantasyPointsDriverRepository, fantasyPointsTeamRepository);
    }

    @Test
    void recordsRepositoryFailureReachesCallerAndIsNotCached() {
        cacheNotifier.publish();
        clearInvocations(resultRepository);
        var failure = new IllegalStateException("Records unavailable");
        when(resultRepository.findForStatistics(0)).thenThrow(failure).thenReturn(java.util.List.of());
        try {
            assertSame(failure, assertThrows(IllegalStateException.class, () -> statisticsController.getRecords()));
            var records = statisticsController.getRecords();
            assertEquals(java.util.List.of(), records.getTeamRecords());
            assertSame(records, statisticsController.getRecords());
            verify(resultRepository, times(2)).findForStatistics(0);
        } finally {
            when(resultRepository.findForStatistics(0)).thenReturn(java.util.List.of());
        }
    }

    @Test
    void fantasyRepositoryFailureReachesCallerAndIsNotCached() {
        cacheNotifier.publish();
        clearInvocations(raceRepository);
        var failure = new IllegalStateException("Classification unavailable");
        when(raceRepository.findBySeason(52)).thenThrow(failure).thenReturn(java.util.List.of());
        try {
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> fantasyController.getFantasyClasification(52)));
            var classification = fantasyController.getFantasyClasification(52);
            assertEquals(52, classification.getSeason());
            assertSame(classification, fantasyController.getFantasyClasification(52));
            verify(raceRepository, times(2)).findBySeason(52);
        } finally {
            when(raceRepository.findBySeason(52)).thenReturn(java.util.List.of());
        }
    }

    @Test
    void recordsAndFantasyHaveSeparateEntriesAndAreEvictedWhenResultsChange() {
        cacheNotifier.publish();
        clearInvocations(resultRepository, raceRepository);
        var records = statisticsController.getRecords();
        var classification = fantasyController.getFantasyClasification(53);
        assertSame(records, statisticsController.getRecords());
        assertSame(classification, fantasyController.getFantasyClasification(53));
        verify(resultRepository).findForStatistics(0);
        verify(raceRepository).findBySeason(53);

        resultService.deleteResults(1);

        statisticsController.getRecords();
        fantasyController.getFantasyClasification(53);
        verify(resultRepository, times(2)).findForStatistics(0);
        verify(raceRepository, times(2)).findBySeason(53);
    }

    @Test
    void fantasyClasificationIsCachedPerSeasonAndPublishingEvictsIt() {
        cacheNotifier.publish();
        clearInvocations(raceRepository);

        var dataset = fantasyController.getFantasyClasification(41);
        assertSame(dataset, fantasyController.getFantasyClasification(41));
        fantasyController.getFantasyClasification(42);
        verify(raceRepository, times(1)).findBySeason(41);
        verify(raceRepository, times(1)).findBySeason(42);
        assertEquals(41, dataset.getSeason());

        cacheNotifier.publish();

        fantasyController.getFantasyClasification(41);
        fantasyController.getFantasyClasification(42);
        verify(raceRepository, times(2)).findBySeason(41);
        verify(raceRepository, times(2)).findBySeason(42);
    }

    @Test
    void recordsAreCachedAndPublishingEvictsTheirKey() {
        cacheNotifier.publish();
        clearInvocations(resultRepository);
        var records = statisticsController.getRecords();
        assertSame(records, statisticsController.getRecords());
        assertEquals(java.util.List.of(), records.getTeamRecords());
        assertEquals(java.util.List.of(), records.getHolderCounts());
        verify(resultRepository, times(1)).findForStatistics(0);

        cacheNotifier.publish();

        statisticsController.getRecords();
        verify(resultRepository, times(2)).findForStatistics(0);
    }

    @Test
    void overviewIsCachedPerSeasonAndPublishingEvictsIt() {
        statisticsController.getOverview(1);
        statisticsController.getOverview(1);
        statisticsController.getOverview(2);
        verify(resultRepository, times(1)).findForOverview(1);
        verify(resultRepository, times(1)).findForOverview(2);

        cacheNotifier.publish();

        statisticsController.getOverview(1);
        statisticsController.getOverview(2);
        verify(resultRepository, times(2)).findForOverview(1);
        verify(resultRepository, times(2)).findForOverview(2);
    }

    @Test
    void headToHeadIsCachedPerSeasonAndPairAndPublishingEvictsIt() {
        cacheNotifier.publish();
        clearInvocations(resultRepository);
        statisticsController.getHeadToHead(31, "Ana", "Bea");
        statisticsController.getHeadToHead(31, "Ana", "Bea");
        statisticsController.getHeadToHead(31, "Bea", "Ana");
        statisticsController.getHeadToHead(32, "Ana", "Bea");
        verify(resultRepository, times(2)).findForStatistics(31);
        verify(resultRepository, times(1)).findForStatistics(32);

        cacheNotifier.publish();

        statisticsController.getHeadToHead(31, "Ana", "Bea");
        statisticsController.getHeadToHead(31, "Bea", "Ana");
        statisticsController.getHeadToHead(32, "Ana", "Bea");
        verify(resultRepository, times(4)).findForStatistics(31);
        verify(resultRepository, times(2)).findForStatistics(32);
    }

    @Test
    void cachedStatisticsStillValidateTheSeasonOnEveryRequest() {
        cacheNotifier.publish();
        statisticsController.getOverview(45);
        statisticsController.getHeadToHead(45, "Ana", "Bea");
        when(seasonRepository.findByNumber(45)).thenReturn(null);
        try {
            assertEquals(404, assertThrows(ResponseStatusException.class,
                    () -> statisticsController.getOverview(45)).getStatusCode().value());
            assertEquals(404, assertThrows(ResponseStatusException.class,
                    () -> statisticsController.getHeadToHead(45, "Ana", "Bea")).getStatusCode().value());
        } finally {
            when(seasonRepository.findByNumber(45)).thenReturn(new Season());
        }
    }

    @Test
    void nameVariantsReuseTheCachedComparison() {
        cacheNotifier.publish();
        clearInvocations(resultRepository);
        var first = statisticsController.getHeadToHead(31, "Ana", "Bea");
        assertSame(first, statisticsController.getHeadToHead(31, " ANA ", " bea "));
        verify(resultRepository, times(1)).findForStatistics(31);
    }

    @Test
    void headToHeadIsEvictedWhenResultsChange() {
        clearInvocations(resultRepository);
        statisticsController.getHeadToHead(33, "Ana", "Bea");
        statisticsController.getHeadToHead(33, "Ana", "Bea");
        verify(resultRepository, times(1)).findForStatistics(33);

        resultService.deleteResults(1);

        statisticsController.getHeadToHead(33, "Ana", "Bea");
        verify(resultRepository, times(2)).findForStatistics(33);
    }

    @Test
    void driverResultLimitsReuseTheCompleteSeasonRanking() {
        Season season = new Season(46L, "Season 46", 46, 2026);
        Team team = new Team(46L, "Bollo", null, null, season);
        Race race = new Race(46L, "Race", "", "", java.time.LocalDateTime.of(2026, 1, 1, 12, 0), season, 1);
        List<Result> rows = java.util.stream.LongStream.rangeClosed(1, 4)
                .mapToObj(id -> new Result(id, race, new Driver(id, "Driver " + id, (int) id, "", season, team),
                        new Position(id, (int) id, 30 - (int) id), 0, 0)).toList();
        when(resultRepository.findBySeason(46)).thenReturn(rows);

        var topThree = resultController.getTotalResultsPerDriver(46, 3);
        var topTen = resultController.getTotalResultsPerDriver(46, 10);
        var full = resultController.getTotalResultsPerDriver(46, null);

        assertEquals(4, full.size());
        assertEquals(List.of("Driver 1", "Driver 2", "Driver 3", "Driver 4"),
                full.stream().map(row -> row.getDriver().getName()).toList());
        assertEquals(full.subList(0, 3), topThree);
        assertEquals(full, topTen);
        verify(resultRepository, times(1)).findBySeason(46);
    }

    @Test
    void driverResultsCacheMissStartsOneReadOnlyTransactionAndHitStartsNone() {
        clearInvocations(transactionManager);

        var full = resultController.getTotalResultsPerDriver(47, null);
        var definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertTrue(definition.getValue().isReadOnly());
        verify(resultRepository).findBySeason(47);

        clearInvocations(transactionManager);
        assertSame(full, resultController.getTotalResultsPerDriver(47, null));
        verifyNoInteractions(transactionManager);
        verify(resultRepository, times(1)).findBySeason(47);
    }

    @Test
    void statsAreCachedAndEvictedWhenResultsChange() {
        resultService.getTotalResultsPerDriver(2);
        resultService.getTotalResultsPerDriver(2);
        verify(resultRepository, times(1)).findBySeason(2);

        resultService.deleteResults(1);

        resultService.getTotalResultsPerDriver(2);
        verify(resultRepository, times(2)).findBySeason(2);
    }

    @Test
    void eightConcurrentRequestsForTheSameKeyComputeOnlyOnce() throws Exception {
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch calling = new CountDownLatch(8);
        // Inspect state on the target bean: fields on the CGLIB proxy are not the target's fields.
        SynchronizedStats target = org.springframework.test.util.AopTestUtils.getTargetObject(synchronizedStats);
        try (var executor = Executors.newFixedThreadPool(8)) {
            var futures = new ArrayList<Future<Integer>>();
            try {
                for (int i = 0; i < 8; i++) {
                    futures.add(executor.submit(() -> {
                        ready.countDown();
                        assertTrue(start.await(5, TimeUnit.SECONDS));
                        calling.countDown();
                        return synchronizedStats.load("concurrent-stats");
                    }));
                }
                assertTrue(ready.await(5, TimeUnit.SECONDS));
                start.countDown();
                assertTrue(calling.await(5, TimeUnit.SECONDS));
                assertTrue(target.bodyEntered.await(5, TimeUnit.SECONDS));
            } finally {
                start.countDown();
                target.releaseBody.countDown();
            }
            for (Future<Integer> future : futures) {
                assertEquals(42, future.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, target.calls.get());
        }
    }
}
