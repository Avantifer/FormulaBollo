package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Stream;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import formula.bollo.config.CacheConfig;
import formula.bollo.config.WebSocketConfig.CacheWebSocketHandler;
import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.*;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.TeamRepository;
import formula.bollo.service.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:profile-cache;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "spring.jpa.properties.hibernate.generate_statistics=true", "spring.jpa.open-in-view=false"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({CacheConfig.class, DriverController.class, TeamController.class, DriverService.class, TeamService.class,
        StatisticsRequestValidator.class,
        ResultService.class, SprintService.class, ResultsVersionService.class, PenaltyService.class,
        RaceService.class, CacheService.class, CacheNotifier.class, ProfileCacheJpaTest.Config.class})
@Isolated
class ProfileCacheJpaTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired CacheManager caches;
    @Autowired CacheNotifier notifier;
    @Autowired DriverController drivers;
    @Autowired TeamController teams;
    @Autowired ResultService results;
    @Autowired SprintService sprints;
    @Autowired ResultsVersionService versions;
    @Autowired PenaltyService penalties;
    @Autowired RaceService races;
    @MockitoSpyBean DriverService driverService;
    @MockitoSpyBean TeamService teamService;
    @MockitoSpyBean DriverRepository driverNames;
    @MockitoSpyBean TeamRepository teamNames;
    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();
    Statistics sql;
    TransactionTemplate transaction;
    MockMvc mvc;
    Long raceId, driverId, teamId, positionId, sprintPositionId, severityId;

    @BeforeEach
    void seedCommittedDataAndUseRealCacheAndTransactions() {
        transaction = new TransactionTemplate(transactions);
        caches.getCache(Constants.CACHE_STATS).clear();
        transaction.executeWithoutResult(status -> {
            Position first = persist(new Position(null, 1, 25));
            Position third = persist(new Position(null, 3, 15));
            SprintPosition sprint = persist(new SprintPosition(null, 1, 8));
            SprintPosition otherSprint = persist(new SprintPosition(null, 3, 6));
            PenaltySeverity severity = persist(new PenaltySeverity(null, "Low"));
            positionId = third.getId();
            sprintPositionId = otherSprint.getId();
            severityId = severity.getId();
            for (int number : List.of(1, 2)) {
                Season season = persist(new Season(null, "Season " + number, number, 2024 + number));
                Race race = persist(new Race(null, "Race", "flag", "circuit",
                        LocalDateTime.of(2026, number, 1, 12, 0), season, 1));
                for (String name : List.of("Ana", "Bea")) {
                    Team team = persist(new Team(null, name, "car", "logo", season));
                    Driver driver = persist(new Driver(null, name, 7, "image", season, team));
                    persist(new Result(null, race, driver, number == 1 && name.equals("Ana") ? first : third, 0, 0));
                    persist(new Sprint(null, race, driver, sprint));
                    persist(new Penalty(null, race, driver, "Penalty", severity, season));
                    if (number == 1 && name.equals("Ana")) {
                        raceId = race.getId();
                        driverId = driver.getId();
                        teamId = team.getId();
                    }
                }
            }
        });
        sql = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        mvc = MockMvcBuilders.standaloneSetup(drivers, teams).build();
        sql.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team"})
    void databaseCanonicalNameControlsCaseWhitespaceAndAccentVariants(String endpoint) {
        // H2 does not provide MariaDB's accent-insensitive collation. The lookup's
        // stored spelling is authoritative, including for equivalences supplied by MariaDB.
        if (endpoint.equals("driver"))
            doReturn(List.of("Ana")).when(driverNames).findCanonicalNames(0, "Aná");
        else
            doReturn(List.of("Ana")).when(teamNames).findCanonicalNames(0, "Aná");
        Object first = read(endpoint, 0, "Ana");
        assertAll(Stream.of("ANA", "Ana ", "\u2003Ana\u2003", "Aná")
                .map(name -> () -> assertThat(read(endpoint, 0, name)).isSameAs(first)));
        if (endpoint.equals("driver"))
            verify(driverService).getAllInfoDriver(anyList());
        else
            verify(teamService).getAllInfoTeam(anyList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team"})
    void nameVariantsAndNullSeasonShareOneComputation(String endpoint) {
        Object first = read(endpoint, null, "Ana");
        assertThat(points(first)).isEqualTo(56);
        for (String name : List.of("Ana", "ANA", "Ana ", "\u2003Ana\u2003")) {
            assertThat(read(endpoint, 0, name)).isSameAs(first);
        }
        assertThat(((com.github.benmanes.caffeine.cache.Cache<?, ?>) caches.getCache(Constants.CACHE_STATS)
                .getNativeCache()).estimatedSize()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 999})
    void invalidStandingsSeasonReturns400AndCachesNothing(int season) throws Exception {
        mvc.perform(request("withDrivers", season, "Ana")).andExpect(status().isBadRequest());
        assertThat(((com.github.benmanes.caffeine.cache.Cache<?, ?>) caches.getCache(Constants.CACHE_STATS)
                .getNativeCache()).estimatedSize()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team", "withDrivers"})
    void secondCallExecutesNoSqlOrTransactionAndKeepsHttpResponse(String endpoint) throws Exception {
        var first = mvc.perform(request(endpoint, 1, "Ana")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("application/json")).andReturn().getResponse();
        long coldQueries = sql.getPrepareStatementCount();
        assertThat(coldQueries).isPositive();
        sql.clear();

        var second = mvc.perform(request(endpoint, 1, "Ana")).andExpect(status().isOk())
                .andReturn().getResponse();

        assertThat(second.getContentAsString()).isEqualTo(first.getContentAsString());
        assertThat(second.getHeaderNames()).containsExactlyInAnyOrderElementsOf(first.getHeaderNames());
        for (String header : first.getHeaderNames())
            assertThat(second.getHeaders(header)).isEqualTo(first.getHeaders(header));
        long warmQueries = endpoint.equals("withDrivers") ? 0 : 1;
        assertThat(sql.getPrepareStatementCount()).as(endpoint + ": warm SELECTs, cold=" + coldQueries)
                .isEqualTo(warmQueries);
        assertThat(sql.getTransactionCount()).isZero();
        System.out.println("Profile cache " + endpoint + ": cold=" + coldQueries + ", warm=" + warmQueries + " queries");
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team", "withDrivers"})
    void seasonsAndNamesHaveSeparateCacheEntries(String endpoint) {
        assertThat(points(read(endpoint, 1, "Ana"))).isEqualTo(33);
        assertThat(points(read(endpoint, 2, "Ana"))).isEqualTo(23);
        if (!endpoint.equals("withDrivers")) {
            assertThat(points(read(endpoint, 1, "Bea"))).isEqualTo(23);
            assertThat(points(read(endpoint, null, "Ana"))).isEqualTo(56);
            assertThat(points(read(endpoint, 0, "Ana"))).isEqualTo(56);
        }
        sql.clear();
        assertThat(points(read(endpoint, 1, "Ana"))).isEqualTo(33);
        assertThat(points(read(endpoint, 2, "Ana"))).isEqualTo(23);
        assertThat(sql.getPrepareStatementCount()).isEqualTo(endpoint.equals("withDrivers") ? 0 : 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team"})
    void notFoundDoesNotStickWithoutAPublish(String endpoint) throws Exception {
        mvc.perform(request(endpoint, 1, "New")).andExpect(status().isOk()).andExpect(content().string(""));
        assertThat(((com.github.benmanes.caffeine.cache.Cache<?, ?>) caches.getCache(Constants.CACHE_STATS)
                .getNativeCache()).estimatedSize()).isZero();
        transaction.executeWithoutResult(status -> {
            Season season = em.find(Driver.class, driverId).getSeason();
            Team team = persist(new Team(null, "New", "car", "logo", season));
            persist(new Driver(null, "New", 9, "image", season, team));
        });
        assertThat(read(endpoint, 1, "New")).isNotNull();
    }

    @Test
    void standingsSeasonZeroIsAcceptedAndCached() throws Exception {
        mvc.perform(request("withDrivers", 0, "Ana")).andExpect(status().isOk())
                .andExpect(content().json("[]"));
        sql.clear();
        mvc.perform(request("withDrivers", 0, "Ana")).andExpect(status().isOk())
                .andExpect(content().json("[]"));
        assertThat(sql.getPrepareStatementCount()).isZero();
        assertThat(sql.getTransactionCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "team", "withDrivers"})
    void exceptionsArePropagatedAndNotCached(String endpoint) {
        var failure = new IllegalStateException("read failed");
        if (endpoint.equals("withDrivers"))
            doThrow(failure).doCallRealMethod().when(teamService).getTeamWithDriversDTO(anyList());
        else
            doThrow(failure).doCallRealMethod().when(driverService).getAllInfoDriver(anyList());
        assertThatThrownBy(() -> read(endpoint, 1, "Ana")).isSameAs(failure);
        assertThat(points(read(endpoint, 1, "Ana"))).isEqualTo(33);
        sql.clear();
        assertThat(points(read(endpoint, 1, "Ana"))).isEqualTo(33);
        assertThat(sql.getPrepareStatementCount()).isEqualTo(endpoint.equals("withDrivers") ? 0 : 1);
    }

    @Test
    void publishRefreshesPointsMetadataAndTitlesOnAllThreeEndpoints() {
        for (String endpoint : List.of("driver", "team", "withDrivers")) read(endpoint, 1, "Ana");
        transaction.executeWithoutResult(status -> {
            Driver driver = em.find(Driver.class, driverId);
            driver.setDriverImage("published-driver");
            driver.getTeam().setLogoImage("published-team");
            Championship title = new Championship();
            title.setDriver(driver);
            persist(title);
            Constructor constructor = new Constructor();
            constructor.setTeam(driver.getTeam());
            persist(constructor);
        });
        notifier.publish();
        DriverInfoDTO driver = drivers.getinfoDriverByName(1, "Ana");
        TeamInfoDTO team = teams.getInfoTeamByName(1, "Ana");
        TeamWithDriversDTO standing = teams.getAllTeamsWithDrivers(1).getFirst();
        assertThat(driver.getDriver().getDriverImage()).isEqualTo("published-driver");
        assertThat(driver.getChampionships()).isEqualTo(1);
        assertThat(team.getTeam().getLogoImage()).isEqualTo("published-team");
        assertThat(team.getConstructors()).isEqualTo(1);
        assertThat(standing.getDrivers().getFirst().getDriver().getDriverImage()).isEqualTo("published-driver");
        assertThat(standing.getTeam().getLogoImage()).isEqualTo("published-team");
    }

    static Stream<Arguments> writes() {
        return Stream.of("driver", "team", "withDrivers").flatMap(endpoint ->
                Stream.of("saveResults", "deleteResults", "saveSprints", "deleteSprints", "saveRace", "penalties")
                        .filter(write -> !endpoint.equals("withDrivers") || !write.equals("penalties"))
                        .map(write -> Arguments.of(endpoint, write)));
    }

    @ParameterizedTest
    @MethodSource("writes")
    void committedWritesRefreshTheAffectedData(String endpoint, String write) {
        Object before = read(endpoint, 1, "Ana");
        String expectedBefore = json.writeValueAsString(before);
        transaction.executeWithoutResult(status -> write(write));
        sql.clear();
        Object after = read(endpoint, 1, "Ana");
        assertThat(sql.getPrepareStatementCount()).isPositive();
        if (endpoint.equals("withDrivers") && write.equals("saveRace"))
            assertThat(json.writeValueAsString(after)).isEqualTo(expectedBefore);
        else
            assertThat(json.writeValueAsString(after)).isNotEqualTo(expectedBefore);
        if (write.equals("saveResults")) assertThat(points(after)).isEqualTo(23);
        if (write.equals("deleteResults")) assertThat(points(after)).isEqualTo(8);
        if (write.equals("saveSprints")) assertThat(points(after)).isEqualTo(31);
        if (write.equals("deleteSprints")) assertThat(points(after)).isEqualTo(25);
        if (write.equals("penalties")) assertThat(json.valueToTree(after).get("penalties").asInt()).isZero();
        if (write.equals("saveRace") && !endpoint.equals("withDrivers"))
            assertThat(json.writeValueAsString(after)).contains("Renamed race");
        sql.clear();
        assertThat(json.writeValueAsString(read(endpoint, 1, "Ana"))).isEqualTo(json.writeValueAsString(after));
        assertThat(sql.getPrepareStatementCount()).isEqualTo(endpoint.equals("withDrivers") ? 0 : 1);
    }

    @Test
    void rolledBackWriteKeepsThePreviousGeneration() {
        String before = json.writeValueAsString(read("driver", 1, "Ana"));
        transaction.executeWithoutResult(status -> {
            write("deleteResults");
            status.setRollbackOnly();
        });
        sql.clear();
        assertThat(json.writeValueAsString(read("driver", 1, "Ana"))).isEqualTo(before);
        assertThat(sql.getPrepareStatementCount()).isEqualTo(1);
    }

    private void write(String write) {
        if (write.equals("deleteResults")) {
            assertThat(results.deleteResults(raceId.intValue()).getStatusCode().value()).isEqualTo(200);
        } else if (write.equals("deleteSprints")) {
            assertThat(sprints.deleteSprints(raceId.intValue()).getStatusCode().value()).isEqualTo(200);
        } else if (write.equals("penalties")) {
            penalties.savePenalties(List.of(), driverId.intValue(), raceId.intValue(), severityId.intValue());
        } else if (write.equals("saveRace")) {
            RaceDTO race = Mappers.getMapper(RaceMapper.class).raceToRaceDTO(em.find(Race.class, raceId));
            race.setName("Renamed race");
            assertThat(races.saveRace(race).getStatusCode().value()).isEqualTo(200);
        } else if (write.equals("saveResults")) {
            Result row = em.createQuery("select r from Result r where r.driver.id = :id", Result.class)
                    .setParameter("id", driverId).getSingleResult();
            ResultDTO dto = Mappers.getMapper(ResultMapper.class).convertResultsToResultsDTO(List.of(row)).getFirst();
            dto.setPosition(new PositionDTO(positionId, 3, 15));
            assertThat(results.saveResults(List.of(dto)).getStatusCode().value()).isEqualTo(200);
        } else if (write.equals("saveSprints")) {
            Sprint row = em.createQuery("select s from Sprint s where s.driver.id = :id", Sprint.class)
                    .setParameter("id", driverId).getSingleResult();
            SprintDTO dto = Mappers.getMapper(SprintMapper.class).convertSprintsToSprintsDTO(List.of(row)).getFirst();
            dto.setPosition(new SprintPositionDTO(sprintPositionId, 3, 6));
            assertThat(sprints.saveSprints(List.of(dto), versions.current(raceId.intValue(), true))
                    .getStatusCode().value()).isEqualTo(200);
        } else throw new IllegalArgumentException(write);
    }

    private Object read(String endpoint, Integer season, String name) {
        return switch (endpoint) {
            case "driver" -> drivers.getinfoDriverByName(season, name);
            case "team" -> teams.getInfoTeamByName(season, name);
            case "withDrivers" -> teams.getAllTeamsWithDrivers(season);
            default -> throw new IllegalArgumentException(endpoint);
        };
    }

    private int points(Object response) {
        var tree = json.valueToTree(response);
        return (tree.isArray() ? tree.get(0) : tree).get("totalPoints").asInt();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request(
            String endpoint, Integer season, String name) {
        var request = switch (endpoint) {
            case "driver" -> get("/drivers/infoDriverByName").param("driverName", name);
            case "team" -> get("/teams/infoTeamByName").param("teamName", name);
            case "withDrivers" -> get("/teams/withDrivers");
            default -> throw new IllegalArgumentException(endpoint);
        };
        return season == null ? request : request.param("season", season.toString());
    }

    @AfterEach
    void cleanCommittedFixtures() {
        transaction.executeWithoutResult(status -> {
            for (String entity : List.of("Championship", "Constructor", "Penalty", "Result", "Sprint",
                    "PenaltySeverity", "Position", "SprintPosition", "Driver", "Team", "Race", "Season", "Cache"))
                em.createQuery("delete from " + entity).executeUpdate();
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
        @Bean SprintMapper sprintMapper() { return Mappers.getMapper(SprintMapper.class); }
        @Bean PenaltyMapper penaltyMapper() { return Mappers.getMapper(PenaltyMapper.class); }
        @Bean SeasonMapper seasonMapper() { return Mappers.getMapper(SeasonMapper.class); }
        @Bean RaceMapper raceMapper() { return Mappers.getMapper(RaceMapper.class); }
    }
}
