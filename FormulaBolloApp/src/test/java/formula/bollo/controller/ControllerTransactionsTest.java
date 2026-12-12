package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.hibernate.LazyInitializationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mapstruct.factory.Mappers;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.cache.interceptor.CacheInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import formula.bollo.config.CacheConfig;
import formula.bollo.entity.Driver;
import formula.bollo.entity.Position;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.entity.Season;
import formula.bollo.entity.Team;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.repository.PenaltyRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.TeamRepository;
import formula.bollo.service.DriverService;
import formula.bollo.service.FantasyClasificationService;
import formula.bollo.service.FantasyPriceService;
import formula.bollo.service.FantasyElectionService;
import formula.bollo.service.ResultService;
import formula.bollo.service.StatisticsService;
import formula.bollo.service.TeamService;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:controller-transactions;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=false",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Execution(ExecutionMode.SAME_THREAD) // comparten la BD H2 y cada test siembra y limpia las mismas filas
@Import({ DriverController.class, ResultService.class, CacheConfig.class,
        ControllerTransactionsTest.Config.class })
class ControllerTransactionsTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired @Qualifier("driverRepository") DriverRepository drivers;
    @Autowired DriverMapper driverMapper;
    @Autowired DriverController driverController;
    @Autowired ResultService resultService;
    @Autowired FantasyController fantasyController;
    @Autowired FantasyClasificationService fantasyClasificationService;
    @Autowired FantasyPriceService fantasyPriceService;
    @Autowired StatisticsController statisticsController;
    @Autowired StatisticsService statisticsService;
    @Autowired @Qualifier("cacheRaces") RaceRepository cacheRaces;
    @Autowired @Qualifier("cacheDrivers") DriverRepository cacheDrivers;
    @Autowired @Qualifier("cacheResults") ResultRepository cacheResults;
    @Autowired @Qualifier("cacheSprints") SprintRepository cacheSprints;
    @Autowired @Qualifier("cachePenalties") PenaltyRepository cachePenalties;
    @Autowired @Qualifier("cacheElections") FantasyElectionRepository cacheElections;
    @Autowired @Qualifier("cacheDriverPoints") FantasyPointsDriverRepository cacheDriverPoints;
    @Autowired @Qualifier("cacheTeamPoints") FantasyPointsTeamRepository cacheTeamPoints;
    @Autowired CacheManager cacheManager;

    Long driverId;

    @BeforeEach
    void seed() {
        reset(fantasyPriceService, cacheRaces, cacheDrivers, cacheResults, cacheSprints,
                cachePenalties, cacheElections, cacheDriverPoints, cacheTeamPoints);
        cacheManager.getCache(Constants.CACHE_STATS).clear();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Season season = new Season(null, "Season 2", 2, 2026);
            em.persist(season);
            Team team = new Team(null, "Bollo", null, null, season);
            em.persist(team);
            Driver driver = new Driver(null, "Ana", 1, null, season, team);
            em.persist(driver);
            driverId = driver.getId();
            Race race = new Race(null, "Race", "flag.png", "circuit.png",
                    LocalDateTime.of(2026, 3, 1, 12, 0), season, 1);
            em.persist(race);
            Position position = new Position(null, 1, 25);
            em.persist(position);
            em.persist(new Result(null, race, driver, position, 1, 1));
        });
    }

    @AfterEach
    void cleanUp() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (String entity : List.of("Result", "Position", "Race", "Driver", "Team", "Season")) {
                em.createQuery("delete from " + entity).executeUpdate();
            }
        });
    }

    @Test
    void getMapsLazyRelationsInsideItsReadTransactionWithoutOpenInView() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        Driver detached = new TransactionTemplate(transactionManager)
                .execute(status -> drivers.findById(driverId).orElseThrow());
        assertThatThrownBy(() -> driverMapper.driverToDriverDTO(detached))
                .isInstanceOf(LazyInitializationException.class);

        List<DriverDTO> response = driverController.getAllDrivers(2);

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(response).singleElement().satisfies(driver -> {
            assertThat(driver.getName()).isEqualTo("Ana");
            assertThat(driver.getTeam().getName()).isEqualTo("Bollo");
            assertThat(driver.getTeam().getSeason().getNumber()).isEqualTo(2);
        });
        verifyNoInteractions(cacheRaces, cacheElections, cacheDriverPoints, cacheTeamPoints, fantasyPriceService);
    }

    @Test
    void postReadingSpecificDriverResultsMapsLazyRelationsInsideServiceTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

        assertThat(resultService.getTotalResultsSpecificPerDriver(2, List.of(driverId)))
                .singleElement().satisfies(points -> {
                    assertThat(points.getTotalPoints()).isEqualTo(26);
                    assertThat(points.getDriver().getTeam().getName()).isEqualTo("Bollo");
                });

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void totalDriverResultsMapLazyRelationsInsideReadOnlyServiceTransaction() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();

        assertThat(resultService.getTotalResultsPerDriver(2))
                .singleElement().satisfies(points -> {
                    assertThat(points.getTotalPoints()).isEqualTo(26);
                    assertThat(points.getDriver().getTeam().getName()).isEqualTo("Bollo");
                    assertThat(points.getDriver().getSeason().getNumber()).isEqualTo(2);
                });

        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertServiceCacheComesBeforeTransaction(resultService, null);
    }

    @Test
    void totalDriverResultsControllerDoesNotOpenATransaction() throws Exception {
        assertThat(ResultController.class.getMethod("getTotalResultsPerDriver", Integer.class, Integer.class)
                .getAnnotation(Transactional.class)).isNull();
    }

    @Test
    void fantasyClassificationCacheStillCachesWithTheTransactionAdvisorEnabled() {
        assertServiceCacheComesBeforeTransaction(fantasyClasificationService, fantasyController);
        when(cacheRaces.findBySeason(2)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            return List.of();
        });

        var classification = fantasyController.getFantasyClasification(2);
        assertThat(classification.getSeason()).isEqualTo(2);
        assertThat(classification.getRaces()).isEmpty();
        assertThat(fantasyController.getFantasyClasification(2)).isSameAs(classification);

        verify(cacheRaces, times(1)).findBySeason(2);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @Test
    void recordsCacheStillCachesWithTheTransactionAdvisorEnabled() {
        assertServiceCacheComesBeforeTransaction(statisticsService, statisticsController);
        when(cacheResults.findForStatistics(0)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
            return List.of();
        });

        var records = statisticsController.getRecords();
        assertThat(records.getTeamRecords()).isEmpty();
        assertThat(statisticsController.getRecords()).isSameAs(records);

        verify(cacheDrivers, times(1)).findForStatistics(0);
        verify(cacheRaces, times(1)).findForStatistics(0);
        verify(cacheResults, times(1)).findForStatistics(0);
        verify(cacheSprints, times(1)).findForStatistics(0);
        verify(cachePenalties, times(1)).findForStatistics(0);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    private void assertServiceCacheComesBeforeTransaction(Object service, Object controller) {
        assertThat(mockingDetails(AopTestUtils.getTargetObject(service)).isMock()).isFalse();
        var advice = Arrays.stream(((Advised) service).getAdvisors())
                .map(advisor -> advisor.getAdvice()).toList();
        assertThat(advice).anyMatch(CacheInterceptor.class::isInstance)
                .anyMatch(TransactionInterceptor.class::isInstance);
        int cacheIndex = java.util.stream.IntStream.range(0, advice.size())
                .filter(index -> advice.get(index) instanceof CacheInterceptor).findFirst().orElseThrow();
        int transactionIndex = java.util.stream.IntStream.range(0, advice.size())
                .filter(index -> advice.get(index) instanceof TransactionInterceptor).findFirst().orElseThrow();
        assertThat(cacheIndex).as("CacheInterceptor must come before TransactionInterceptor")
                .isLessThan(transactionIndex);
        if (controller instanceof Advised advised) {
            assertThat(Arrays.stream(advised.getAdvisors()).map(advisor -> advisor.getAdvice()))
                    .noneMatch(CacheInterceptor.class::isInstance);
            if (controller instanceof StatisticsController) {
                assertThat(Arrays.stream(advised.getAdvisors()).map(advisor -> advisor.getAdvice()))
                        .noneMatch(TransactionInterceptor.class::isInstance);
            }
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        DriverMapper driverMapper() {
            return Mappers.getMapper(DriverMapper.class);
        }

        @Bean
        DriverService driverService() {
            return mock(DriverService.class);
        }

        @Bean
        ResultMapper resultMapper() {
            return mock(ResultMapper.class);
        }

        @Bean
        FantasyClasificationService fantasyClasificationService(@Qualifier("cacheRaces") RaceRepository races,
                @Qualifier("cacheElections") FantasyElectionRepository elections,
                @Qualifier("cacheDriverPoints") FantasyPointsDriverRepository driverPoints,
                @Qualifier("cacheTeamPoints") FantasyPointsTeamRepository teamPoints) {
            return new FantasyClasificationService(races, elections, driverPoints, teamPoints,
                    mock(AccountMapper.class), mock(DriverMapper.class), mock(TeamMapper.class));
        }

        @Bean RaceRepository cacheRaces() { return mock(RaceRepository.class); }
        @Bean DriverRepository cacheDrivers() { return mock(DriverRepository.class); }
        @Bean TeamRepository cacheTeams() { return mock(TeamRepository.class); }
        @Bean ResultRepository cacheResults() { return mock(ResultRepository.class); }
        @Bean SprintRepository cacheSprints() { return mock(SprintRepository.class); }
        @Bean PenaltyRepository cachePenalties() { return mock(PenaltyRepository.class); }
        @Bean FantasyElectionRepository cacheElections() { return mock(FantasyElectionRepository.class); }
        @Bean FantasyPointsDriverRepository cacheDriverPoints() { return mock(FantasyPointsDriverRepository.class); }
        @Bean FantasyPointsTeamRepository cacheTeamPoints() { return mock(FantasyPointsTeamRepository.class); }

        @Bean
        StatisticsService statisticsService(@Qualifier("cacheDrivers") DriverRepository drivers,
                @Qualifier("cacheTeams") TeamRepository teams, @Qualifier("cacheRaces") RaceRepository races,
                @Qualifier("cacheResults") ResultRepository results, @Qualifier("cacheSprints") SprintRepository sprints,
                @Qualifier("cachePenalties") PenaltyRepository penalties) {
            return new StatisticsService(drivers, teams, races, results, sprints, penalties,
                    mock(DriverService.class), mock(TeamService.class));
        }

        @Bean
        StatisticsController statisticsController(StatisticsService service) {
            return new StatisticsController(service, mock(StatisticsRequestValidator.class));
        }

        @Bean
        FantasyPriceService fantasyPriceService() {
            return mock(FantasyPriceService.class);
        }

        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(Constants.CACHE_STATS);
        }

        @Bean
        FantasyController fantasyController(@Qualifier("fantasyPointsDriverRepository") FantasyPointsDriverRepository driverPoints,
                FantasyPriceDriverRepository driverPrices, FantasyPriceTeamRepository teamPrices,
                @Qualifier("fantasyPointsTeamRepository") FantasyPointsTeamRepository teamPoints, FantasyClasificationService service,
                FantasyPriceService prices) {
            return new FantasyController(service,
                    prices, mock(FantasyElectionService.class), mock(StatisticsRequestValidator.class));
        }
    }
}
