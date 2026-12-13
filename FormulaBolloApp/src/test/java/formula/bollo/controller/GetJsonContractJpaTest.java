package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.service.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:get-json-contract;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
        "spring.jpa.open-in-view=false", "fantasy.election.enabled=true",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=OFF"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Execution(ExecutionMode.SAME_THREAD)
@Import({PenaltyController.class, FantasyController.class, SeasonController.class, TeamController.class,
        RaceController.class, ResultController.class, DriverController.class, PenaltySeverityController.class, CacheController.class,
        PenaltyService.class, FantasyElectionService.class, FantasyPriceService.class, FantasyClasificationService.class,
        TeamService.class, DriverService.class, RaceService.class, ResultService.class, ResultsVersionService.class, CacheService.class,
        StatisticsRequestValidator.class, GetJsonContractJpaTest.Config.class})
class GetJsonContractJpaTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired PenaltyController penalties;
    @Autowired FantasyController fantasy;
    @Autowired SeasonController seasons;
    @Autowired TeamController teams;
    @Autowired RaceController races;
    @Autowired ResultController results;
    @Autowired DriverController drivers;
    @Autowired PenaltySeverityController severities;
    @Autowired CacheController cache;
    MockMvc mvc;
    Long raceId;
    Long nextRaceId;
    Long driverId;
    Long teamId;
    Long severityId;

    @BeforeEach
    void seedCommittedRelationsAndUseTransactionalControllerBeans() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            Season season = persist(new Season(null, "Season", Constants.ACTUAL_SEASON, 2026));
            Team team = persist(new Team(null, "Bollo", "car.png", "team.png", season));
            Team unclassified = persist(new Team(null, "Unclassified", "other-car.png", "other.png", season));
            Driver ana = persist(new Driver(null, "Ana", 1, "ana.png", season, team));
            Driver bea = persist(new Driver(null, "Bea", 2, "bea.png", season, team));
            Driver cris = persist(new Driver(null, "Cris", 3, "cris.png", season, unclassified));
            Race race = persist(new Race(null, "GP", "flag.png", "circuit.png",
                    LocalDateTime.of(2026, 1, 1, 12, 0), season, 1));
            Race next = persist(new Race(null, "Next", "next-flag.png", "next-circuit.png",
                    race.getDateStart().plusDays(7), season, 0));
            Position win = persist(new Position(null, 1, 25));
            persist(new Result(null, race, ana, win, 1, 1));
            persist(new Result(null, race, bea, null, 0, 0));
            PenaltySeverity severity = persist(new PenaltySeverity(null, "Grave"));
            persist(new Penalty(null, race, ana, "Collision.", severity, season));
            Account account = persist(new Account(null, "ana", "hash", 0, "ana@example.com", true, null, 0, 0));
            persist(new FantasyElection(null, account, ana, bea, cris, team, unclassified, race));
            for (Driver driver : List.of(ana, bea, cris)) {
                persist(new FantasyPriceDriver(null, driver, race, 5_000_000));
                persist(new FantasyPriceDriver(null, driver, next, 6_000_000));
                persist(new FantasyPointsDriver(null, driver, race, 12));
            }
            for (Team value : List.of(team, unclassified)) {
                persist(new FantasyPriceTeam(null, value, race, 10_000_000));
                persist(new FantasyPriceTeam(null, value, next, 11_000_000));
                persist(new FantasyPointsTeam(null, value, race, 8));
            }
            persist(new Cache("general_cache", 7));
            raceId = race.getId();
            nextRaceId = next.getId();
            driverId = ana.getId();
            teamId = team.getId();
            severityId = severity.getId();
        });
        // No surrounding test transaction and no OpenEntityManagerInViewFilter: lazy mapping belongs to the controllers.
        mvc = MockMvcBuilders.standaloneSetup(penalties, fantasy, seasons, teams, races, results, drivers, severities, cache).build();
    }

    @ParameterizedTest(name = "GET {0} matches the frontend JSON model")
    @ValueSource(strings = {
            "/penalties/totalPerRace", "/penalties/totalPerDriver", "/penalties/perDriverPerRace",
            "/fantasy/allDriverPrices", "/fantasy/allTeamPrices", "/fantasy/driverPrice", "/fantasy/driverPoints",
            "/fantasy/teamPrice", "/fantasy/teamPoints", "/fantasy/fantasyElection", "/fantasy/clasification",
            "/fantasy/adminPrices", "/fantasy/electionStatus",
            "/seasons/all", "/seasons/actual", "/seasons/byTeamName", "/seasons/byDriverName", "/seasons/fantasy",
            "/teams/all", "/teams/withDrivers", "/teams/infoTeamByName",
            "/races/all", "/races/allFinishedAndActual", "/races/actual",
            "/results/totalPerDriver", "/results/raceByPilots", "/results/raceByTeams",
            "/drivers/infoDriverByName", "/penaltiesSeverity/all", "/cache/current"
    })
    void getSerializesSeededDataWithTheFieldsReadByTheFrontend(String path) throws Exception {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        var request = get(path).principal(() -> "ana")
                .param("raceId", (path.equals("/fantasy/allDriverPrices") || path.equals("/fantasy/allTeamPrices")
                        || path.equals("/fantasy/adminPrices") ? nextRaceId : raceId).toString())
                .param("driverId", driverId.toString()).param("teamId", teamId.toString())
                .param("severityId", severityId.toString()).param("season", String.valueOf(Constants.ACTUAL_SEASON))
                .param("numberSeason", String.valueOf(Constants.ACTUAL_SEASON))
                .param("driverName", "Ana").param("teamName", "Bollo");
        ResultActions response = mvc.perform(request).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("application/json"));

        if (path.startsWith("/penalties/")) {
            response.andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].reason").value("Collision."));
            fields(response, "$[0]", "id", "race", "driver", "penaltySeverity", "season");
            driver(response, "$[0].driver");
            race(response, "$[0].race");
            season(response, "$[0].season");
            response.andExpect(jsonPath("$[0].penaltySeverity.severity").value("Grave"));
            response.andExpect(jsonPath("$[0].driver.id").value(driverId.intValue()))
                    .andExpect(jsonPath("$[0].race.id").value(raceId.intValue()))
                    .andExpect(jsonPath("$[0].penaltySeverity.id").value(severityId.intValue()));
        } else if (path.equals("/fantasy/fantasyElection")) {
            fields(response, "$", "id", "driverOne", "driverTwo", "driverThree", "teamOne", "teamTwo", "race");
            for (String pick : List.of("driverOne", "driverTwo", "driverThree")) driver(response, "$." + pick);
            for (String pick : List.of("teamOne", "teamTwo")) team(response, "$." + pick);
            response.andExpect(jsonPath("$.driverOne.name").value("Ana"));
            race(response, "$.race");
        } else if (path.equals("/fantasy/clasification")) {
            response.andExpect(jsonPath("$.season").value(Constants.ACTUAL_SEASON))
                    .andExpect(jsonPath("$.races", hasSize(2))).andExpect(jsonPath("$.entries", hasSize(1)))
                    .andExpect(jsonPath("$.entries[0].points").value(52))
                    .andExpect(jsonPath("$.entries[0].account.username").value("ana"))
                    .andExpect(jsonPath("$.entries[0].drivers", hasSize(3)))
                    .andExpect(jsonPath("$.entries[0].teams", hasSize(2)));
            fields(response, "$.races[0]", "id", "name", "order", "finished");
            fields(response, "$.entries[0]", "raceId", "account.id");
            fields(response, "$.entries[0].drivers[0]", "driverId", "points");
            fields(response, "$.entries[0].teams[0]", "teamId", "points");
            driver(response, "$.drivers[0]");
            team(response, "$.teams[0]");
        } else if (path.equals("/fantasy/adminPrices")) {
            response.andExpect(jsonPath("$.drivers", hasSize(3))).andExpect(jsonPath("$.teams", hasSize(2)));
            for (String group : List.of("drivers", "teams")) fields(response, "$." + group + "[0]", "id", "name", "storedPrice", "suggestedPrice");
            response.andExpect(jsonPath("$.drivers[0].storedPrice").value(6_000_000))
                    .andExpect(jsonPath("$.teams[0].storedPrice").value(11_000_000));
        } else if (path.equals("/fantasy/electionStatus")) {
            response.andExpect(jsonPath("$.enabled").value(true));
        } else if (path.startsWith("/fantasy/")) {
            boolean drivers = path.contains("Driver") || path.contains("driver");
            boolean prices = path.contains("Price");
            boolean all = path.contains("/all");
            response.andExpect(jsonPath("$", hasSize(all ? (drivers ? 3 : 2) : (prices ? 2 : 1))));
            fields(response, "$[0]", "id", "race", prices ? "price" : "points");
            if (drivers) driver(response, "$[0].driver"); else team(response, "$[0].team");
            race(response, "$[0].race");
            if (all) {
                response.andExpect(jsonPath("$[0].race.id").value(nextRaceId.intValue()))
                        .andExpect(jsonPath("$[0].price").value(drivers ? 6_000_000 : 11_000_000));
                response.andExpect(jsonPath("$[0].fantasyInfo.totalPoints").value(drivers ? 12 : 8))
                        .andExpect(jsonPath("$[0].fantasyInfo.averagePoints").doesNotExist())
                        .andExpect(jsonPath("$[0].fantasyInfo.differencePrice").value(drivers ? 20.0 : 10.0));
            } else if (!prices) response.andExpect(jsonPath("$[0].points").value(drivers ? 12 : 8));
            if (prices) {
                fields(response, "$[0].fantasyInfo", "totalPoints", "differencePrice");
                response.andExpect(jsonPath("$[0].fantasyInfo", aMapWithSize(2)))
                        .andExpect(jsonPath("$[0].fantasyInfo.averagePoints").doesNotExist());
            }
        } else if (path.startsWith("/seasons/")) {
            String base = path.endsWith("/actual") ? "$" : "$[0]";
            if (!path.endsWith("/actual")) response.andExpect(jsonPath("$", hasSize(1)));
            season(response, base);
        } else if (path.equals("/teams/withDrivers")) {
            response.andExpect(jsonPath("$", hasSize(2))).andExpect(jsonPath("$[0].totalPoints").value(26))
                    .andExpect(jsonPath("$[0].drivers", hasSize(2))).andExpect(jsonPath("$[0].rank").value(1));
            team(response, "$[0].team");
            fields(response, "$[0]", "positionChange", "positionChangeAmount");
            response.andExpect(jsonPath("$[0].drivers[0].totalPoints").value(26))
                    .andExpect(jsonPath("$[0].drivers[0].driver.name").value("Ana"));
            driver(response, "$[0].drivers[0].driver");
        } else if (path.equals("/teams/infoTeamByName")) {
            teamInfo(response);
            response.andExpect(jsonPath("$.totalPoints").value(26)).andExpect(jsonPath("$.bestPosition").value(1))
                    .andExpect(jsonPath("$.averagePosition").value(1.0))
                    .andExpect(jsonPath("$.last5Results", hasSize(1)))
                    .andExpect(jsonPath("$.last5Results[0].totalPoints").value(26))
                    .andExpect(jsonPath("$.last5Results[0].results", hasSize(2)));
            fields(response, "$.last5Results[0]", "hasFastLap", "hasPole");
            race(response, "$.last5Results[0].race");
            driver(response, "$.last5Results[0].results[0].driver");
            fields(response, "$.last5Results[0].results[0]", "pole", "fastlap", "points");
            response.andExpect(jsonPath("$.last5Results[0].results[?(@.driver.name == 'Ana')].points",
                    org.hamcrest.Matchers.contains(26)));
            // The frontend explicitly permits null positions for a team with no classified results.
            ResultActions empty = mvc.perform(get(path).param("season", String.valueOf(Constants.ACTUAL_SEASON))
                    .param("teamName", "Unclassified")).andExpect(status().isOk());
            teamInfo(empty);
            empty.andExpect(jsonPath("$.totalPoints").value(0)).andExpect(jsonPath("$.bestPosition").hasJsonPath())
                    .andExpect(jsonPath("$.bestPosition").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.averagePosition").hasJsonPath())
                    .andExpect(jsonPath("$.averagePosition").value(org.hamcrest.Matchers.nullValue()));
        } else if (path.equals("/drivers/infoDriverByName")) {
            response.andExpect(jsonPath("$.totalPoints").value(26))
                    .andExpect(jsonPath("$.last5Results[0].points").value(26));
            fields(response, "$.last5Results[0]", "pole", "fastlap", "position");
        } else if (path.equals("/results/raceByPilots") || path.equals("/results/raceByTeams")) {
            String rows = path.endsWith("raceByTeams") ? "$[0].results" : "$";
            response.andExpect(jsonPath(rows, hasSize(2)))
                    .andExpect(jsonPath(rows + "[0].points").value(26))
                    .andExpect(jsonPath(rows + "[1].points").value(0));
            fields(response, rows + "[0]", "id", "race", "driver", "position", "fastlap", "pole");
        } else if (path.equals("/teams/all")) {
            response.andExpect(jsonPath("$", hasSize(2)));
            team(response, "$[0]");
        } else if (path.startsWith("/races/")) {
            boolean actual = path.endsWith("/actual");
            if (!actual) response.andExpect(jsonPath("$", hasSize(2)));
            race(response, actual ? "$" : "$[0]");
            if (actual) response.andExpect(jsonPath("$.id").value(nextRaceId.intValue()));
        } else if (path.equals("/results/totalPerDriver")) {
            response.andExpect(jsonPath("$", hasSize(2))).andExpect(jsonPath("$[0].totalPoints").value(26))
                    .andExpect(jsonPath("$[0].rank").value(1));
            fields(response, "$[0]", "positionChange", "positionChangeAmount");
            driver(response, "$[0].driver");
        } else if (path.equals("/penaltiesSeverity/all")) {
            response.andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].id").value(severityId.intValue()))
                    .andExpect(jsonPath("$[0].severity").value("Grave"));
        } else {
            response.andExpect(content().string("7"));
        }
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/teams/withDrivers", "/fantasy/clasification"})
    void standingsRejectInvalidSeasonsAndAcceptZero(String path) throws Exception {
        String parameter = path.startsWith("/teams/") ? "season" : "numberSeason";
        for (String invalid : List.of("-1", "999")) {
            mvc.perform(get(path).param(parameter, invalid)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(path).param(parameter, "0")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"driverPrice", "driverPoints", "teamPrice", "teamPoints"})
    void fantasyHistoryUsesSubjectSeasonAndCalendarOrder(String route) throws Exception {
        List<Long> expected = new TransactionTemplate(transactions).execute(status -> {
            Driver driver = em.find(Driver.class, driverId);
            Team team = em.find(Team.class, teamId);
            Race race = em.find(Race.class, raceId);
            Race next = em.find(Race.class, nextRaceId);
            Race early = persist(new Race(null, "Early", "flag.png", "circuit.png",
                    race.getDateStart().minusDays(7), race.getSeason(), 1));
            Race tie = persist(new Race(null, "Same date", "flag.png", "circuit.png",
                    early.getDateStart(), race.getSeason(), 1));
            Season other = persist(new Season(null, "Other", Constants.ACTUAL_SEASON + 1, 2027));
            Race foreign = persist(new Race(null, "Foreign", "flag.png", "circuit.png",
                    early.getDateStart().minusDays(7), other, 1));
            for (Race value : List.of(tie, early, foreign)) {
                persist(new FantasyPriceDriver(null, driver, value, 7_000_000));
                persist(new FantasyPriceTeam(null, team, value, 12_000_000));
                persist(new FantasyPointsDriver(null, driver, value, 15));
                persist(new FantasyPointsTeam(null, team, value, 10));
            }
            persist(new FantasyPointsDriver(null, driver, next, 16));
            persist(new FantasyPointsTeam(null, team, next, 11));
            return List.of(early.getId(), tie.getId(), raceId, nextRaceId);
        });

        var statistics = em.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        ResultActions response = mvc.perform(get("/fantasy/" + route).param("driverId", driverId.toString())
                        .param("teamId", teamId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(expected.size())));
        for (int i = 0; i < expected.size(); i++) {
            response.andExpect(jsonPath("$[" + i + "].race.id").value(expected.get(i).intValue()));
        }
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"driverPrice", "driverPoints", "teamPrice", "teamPoints"})
    void fantasyHistoryOfUnknownSubjectIsEmpty(String route) throws Exception {
        mvc.perform(get("/fantasy/" + route).param("driverId", "2147483647")
                        .param("teamId", "2147483647"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    private void teamInfo(ResultActions response) throws Exception {
        team(response, "$.team");
        fields(response, "$", "poles", "fastlaps", "racesFinished", "totalPoints", "constructors", "penalties",
                "victories", "podiums", "last5Results");
    }

    private void driver(ResultActions response, String base) throws Exception {
        fields(response, base, "id", "name", "number", "driverImage");
        season(response, base + ".season");
        team(response, base + ".team");
    }

    private void team(ResultActions response, String base) throws Exception {
        fields(response, base, "id", "name", "carImage", "logoImage");
        season(response, base + ".season");
    }

    private void race(ResultActions response, String base) throws Exception {
        fields(response, base, "id", "name", "flagImage", "circuitImage", "dateStart", "finished");
        season(response, base + ".season");
    }

    private void season(ResultActions response, String base) throws Exception {
        fields(response, base, "id", "name", "year");
        response.andExpect(jsonPath(base + ".number").value(Constants.ACTUAL_SEASON));
        response.andExpect(jsonPath(base + ".year").value("2026"));
    }

    private void fields(ResultActions response, String base, String... names) throws Exception {
        for (String name : names) response.andExpect(jsonPath(base + "." + name).exists());
    }

    @AfterEach
    void cleanCommittedFixtures() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (String entity : List.of("FantasyElection", "FantasyPriceDriver", "FantasyPriceTeam",
                    "FantasyPointsDriver", "FantasyPointsTeam", "Penalty", "Result", "PenaltySeverity",
                    "Position", "Account", "Driver", "Team", "Race", "Season", "Cache")) {
                em.createQuery("delete from " + entity).executeUpdate();
            }
        });
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }

    @TestConfiguration
    static class Config {
        @Bean Clock clock() { return Clock.fixed(Instant.parse("2025-01-01T00:00:00Z"), ZoneOffset.UTC); }
        @Bean PenaltyMapper penaltyMapper() { return Mappers.getMapper(PenaltyMapper.class); }
        @Bean PenaltySeverityMapper penaltySeverityMapper() { return Mappers.getMapper(PenaltySeverityMapper.class); }
        @Bean SeasonMapper seasonMapper() { return Mappers.getMapper(SeasonMapper.class); }
        @Bean TeamMapper teamMapper() { return Mappers.getMapper(TeamMapper.class); }
        @Bean DriverMapper driverMapper() { return Mappers.getMapper(DriverMapper.class); }
        @Bean RaceMapper raceMapper() { return Mappers.getMapper(RaceMapper.class); }
        @Bean ResultMapper resultMapper() { return Mappers.getMapper(ResultMapper.class); }
        @Bean AccountMapper accountMapper() { return Mappers.getMapper(AccountMapper.class); }
        @Bean FantasyPriceMapper fantasyPriceMapper() { return Mappers.getMapper(FantasyPriceMapper.class); }
        @Bean FantasyPointsMapper fantasyPointsMapper() { return Mappers.getMapper(FantasyPointsMapper.class); }
        @Bean FantasyElectionMapper fantasyElectionMapper() { return Mappers.getMapper(FantasyElectionMapper.class); }
        // These collaborators serve writes only; every GET above uses real services and repositories.
        @Bean RaceCloseService raceCloseService() { return mock(RaceCloseService.class); }
        @Bean CacheNotifier cacheNotifier() { return mock(CacheNotifier.class); }
    }
}
