package formula.bollo.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDateTime;
import java.util.List;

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

import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.service.*;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:scoring-parity;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ResultController.class, TeamController.class, DriverController.class, StatisticsController.class,
        ResultService.class, TeamService.class, DriverService.class, StatisticsService.class, ResultsVersionService.class,
        StatisticsRequestValidator.class, ScoringParityJpaTest.Config.class})
class ScoringParityJpaTest {
    @Autowired EntityManager em;
    @Autowired ResultController results;
    @Autowired TeamController teams;
    @Autowired DriverController drivers;
    @Autowired StatisticsController statistics;

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void publishedPointsAgreeAcrossStandingsFichesAndStatisticsAndIgnoreUnfinishedResults(int scope) throws Exception {
        Season season = persist(new Season(null, "Season", 2, 2026));
        Team team = persist(new Team(null, "Bollo", null, null, season));
        Driver ana = persist(new Driver(null, "Ana", 1, null, season, team));
        Driver bea = persist(new Driver(null, "Bea", 2, null, season, team));
        Driver cris = persist(new Driver(null, "Cris", 3, null, season, team));
        Race first = persist(new Race(null, "First", "flag.png", "circuit.png",
                LocalDateTime.of(2026, 1, 1, 12, 0), season, 1));
        Race second = persist(new Race(null, "Second", "flag.png", "circuit.png", first.getDateStart().plusDays(7), season, 1));
        Race next = persist(new Race(null, "Next", "flag.png", "circuit.png", first.getDateStart().plusDays(14), season, 0));
        Position win = persist(new Position(null, 1, 25));
        Position runnerUp = persist(new Position(null, 2, 18));
        SprintPosition sprintWin = persist(new SprintPosition(null, 1, 8));
        SprintPosition sprintSecond = persist(new SprintPosition(null, 2, 7));
        persist(new Result(null, first, ana, win, 0, 1));
        persist(new Result(null, first, bea, null, 1, 0));
        persist(new Result(null, first, cris, runnerUp, 0, 0));
        persist(new Result(null, second, ana, runnerUp, 1, 0));
        persist(new Result(null, second, bea, null, 0, 0));
        persist(new Result(null, second, cris, win, 0, 1));
        persist(new Sprint(null, first, ana, sprintWin));
        persist(new Sprint(null, first, bea, sprintSecond));
        persist(new Sprint(null, first, cris, null));
        // Los resultados y sprints guardados siguen ocultos hasta cerrar la carrera.
        for (Driver driver : List.of(ana, bea, cris)) {
            persist(new Sprint(null, next, driver, sprintWin));
            persist(new Result(null, next, driver, win, 1, 1));
        }
        Long firstId = first.getId();
        Long secondId = second.getId();
        em.flush();
        em.clear();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(results, teams, drivers, statistics).build();

        String seasonNumber = Integer.toString(scope);
        ResultActions standings = mvc.perform(get("/results/totalPerDriver").param("season", seasonNumber))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(3)));
        ResultActions teamStandings = mvc.perform(get("/teams/withDrivers").param("season", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].totalPoints").value(103))
                .andExpect(jsonPath("$[0].drivers", hasSize(3)));
        ResultActions overview = mvc.perform(get("/statistics/overview").param("season", seasonNumber))
                .andExpect(status().isOk()).andExpect(jsonPath("$.teams[0].totalPoints").value(103))
                .andExpect(jsonPath("$.driverEvolution.races[*].id", contains(firstId.intValue(), secondId.intValue())))
                .andExpect(jsonPath("$.teamEvolution.series[0].cumulative", contains(59, 103)));
        String[] names = {"Ana", "Bea", "Cris"};
        int[] totals = {52, 8, 43};
        int[] firstTotals = {33, 8, 18};
        for (int i = 0; i < names.length; i++) {
            String filter = "[?(@.driver.name == '" + names[i] + "')]";
            standings.andExpect(jsonPath("$" + filter + ".totalPoints", contains(totals[i])));
            teamStandings.andExpect(jsonPath("$[0].drivers" + filter + ".totalPoints", contains(totals[i])));
            overview.andExpect(jsonPath("$.drivers" + filter + ".totalPoints", contains(totals[i])))
                    .andExpect(jsonPath("$.driverEvolution.series" + filter + ".cumulative[0]", contains(firstTotals[i])))
                    .andExpect(jsonPath("$.driverEvolution.series" + filter + ".cumulative[1]", contains(totals[i])));
            mvc.perform(get("/drivers/infoDriverByName").param("season", seasonNumber).param("driverName", names[i]))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalPoints").value(totals[i]));
        }
        // Race results and recent-result fiches contain race points only, excluding the 15 sprint points.
        mvc.perform(get("/results/raceByTeams").param("raceId", firstId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].results", hasSize(3)))
                .andExpect(jsonPath("$[0].totalPoints").value(44));
        mvc.perform(get("/results/raceByTeams").param("raceId", secondId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].totalPoints").value(44));
        mvc.perform(get("/teams/infoTeamByName").param("season", seasonNumber).param("teamName", "Bollo"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPoints").value(103))
                .andExpect(jsonPath("$.last5Results", hasSize(2)))
                .andExpect(jsonPath("$.last5Results[*].totalPoints", contains(44, 44)))
                .andExpect(jsonPath("$.last5Results[0].results", hasSize(3)))
                .andExpect(jsonPath("$.last5Results[1].results", hasSize(3)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void unfinishedResultsDoNotChangeStandingsCountersOrRecentRaces(int scope) throws Exception {
        Season season = persist(new Season(null, "Season", 2, 2026));
        Team team = persist(new Team(null, "Bollo", null, null, season));
        Driver ana = persist(new Driver(null, "Ana", 1, null, season, team));
        Position fourth = persist(new Position(null, 4, 12));
        Position win = persist(new Position(null, 1, 25));
        SprintPosition sprintWin = persist(new SprintPosition(null, 1, 8));
        for (int day = 1; day <= 6; day++) {
            Race race = persist(new Race(null, "GP " + day, "", "",
                    LocalDateTime.of(2026, 1, day, 12, 0), season, 1));
            persist(new Result(null, race, ana, fourth, 0, 0));
            if (day == 1) persist(new Sprint(null, race, ana, sprintWin));
        }
        Race pending = persist(new Race(null, "Pending", "", "",
                LocalDateTime.of(2026, 1, 7, 12, 0), season, 0));
        persist(new Result(null, pending, ana, win, 1, 1));
        persist(new Sprint(null, pending, ana, sprintWin));
        em.flush();
        em.clear();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(results, teams, drivers, statistics).build();
        String seasonNumber = Integer.toString(scope);

        assertAll(
                () -> mvc.perform(get("/results/totalPerDriver").param("season", seasonNumber))
                        .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                        .andExpect(jsonPath("$[0].totalPoints").value(80)),
                () -> mvc.perform(post("/results/totalPerSpecificDrivers").param("season", seasonNumber)
                        .contentType("application/json").content("[" + ana.getId() + "]"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)))
                        .andExpect(jsonPath("$[0].totalPoints").value(80)),
                () -> mvc.perform(get("/teams/withDrivers").param("season", "2"))
                        .andExpect(status().isOk()).andExpect(jsonPath("$[0].totalPoints").value(80))
                        .andExpect(jsonPath("$[0].drivers[0].totalPoints").value(80)),
                () -> assertPublishedCard(mvc.perform(get("/drivers/infoDriverByName")
                        .param("season", seasonNumber).param("driverName", "Ana")))
                        .andExpect(jsonPath("$.last5Results[*].race.name", contains("GP 6", "GP 5", "GP 4", "GP 3", "GP 2"))),
                () -> assertPublishedCard(mvc.perform(get("/teams/infoTeamByName")
                        .param("season", seasonNumber).param("teamName", "Bollo")))
                        .andExpect(jsonPath("$.last5Results[*].race.name", contains("GP 6", "GP 5", "GP 4", "GP 3", "GP 2")))
                        .andExpect(jsonPath("$.last5Results[*].totalPoints", contains(12, 12, 12, 12, 12))));
    }

    private ResultActions assertPublishedCard(ResultActions card) throws Exception {
        return card.andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPoints").value(80))
                .andExpect(jsonPath("$.poles").value(0)).andExpect(jsonPath("$.fastlaps").value(0))
                .andExpect(jsonPath("$.racesFinished").value(6)).andExpect(jsonPath("$.victories").value(0))
                .andExpect(jsonPath("$.podiums").value(0)).andExpect(jsonPath("$.bestPosition").value(4))
                .andExpect(jsonPath("$.averagePosition").value(4.0)).andExpect(jsonPath("$.last5Results", hasSize(5)));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 2})
    void unfinishedOvertakeDoesNotChangeDriverOrTeamRanks(int scope) throws Exception {
        Season season = persist(new Season(null, "Season", 2, 2026));
        Driver ana = persist(new Driver(null, "Ana", 1, null, season,
                persist(new Team(null, "Alpha", null, null, season))));
        Driver bea = persist(new Driver(null, "Bea", 2, null, season,
                persist(new Team(null, "Beta", null, null, season))));
        Race first = persist(new Race(null, "First", "", "", LocalDateTime.of(2026, 1, 1, 12, 0), season, 1));
        Race pending = persist(new Race(null, "Pending", "", "", first.getDateStart().plusDays(7), season, 0));
        Position win = persist(new Position(null, 1, 25));
        Position second = persist(new Position(null, 2, 18));
        Position fourth = persist(new Position(null, 4, 12));
        persist(new Result(null, first, ana, win, 0, 0));
        persist(new Result(null, first, bea, second, 0, 0));
        persist(new Result(null, pending, ana, fourth, 0, 0));
        persist(new Result(null, pending, bea, win, 0, 0));
        em.flush();
        em.clear();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(results, teams, drivers).build();
        String seasonNumber = Integer.toString(scope);

        assertAll(
                () -> assertPublishedRanks(mvc.perform(get("/results/totalPerDriver").param("season", seasonNumber)), "driver", "Ana", "Bea"),
                () -> assertPublishedRanks(mvc.perform(post("/results/totalPerSpecificDrivers").param("season", seasonNumber)
                        .contentType("application/json").content("[" + ana.getId() + "," + bea.getId() + "]")), "driver", "Ana", "Bea"),
                () -> assertPublishedRanks(mvc.perform(get("/teams/withDrivers").param("season", "2")), "team", "Alpha", "Beta"));
    }

    private void assertPublishedRanks(ResultActions standings, String entity, String first, String second) throws Exception {
        standings.andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0]." + entity + ".name").value(first))
                .andExpect(jsonPath("$[0].totalPoints").value(25)).andExpect(jsonPath("$[0].rank").value(1))
                .andExpect(jsonPath("$[0].positionChange").value("SAME")).andExpect(jsonPath("$[0].positionChangeAmount").value(0))
                .andExpect(jsonPath("$[1]." + entity + ".name").value(second))
                .andExpect(jsonPath("$[1].totalPoints").value(18)).andExpect(jsonPath("$[1].rank").value(2))
                .andExpect(jsonPath("$[1].positionChange").value("DROPPED")).andExpect(jsonPath("$[1].positionChangeAmount").value(1));
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }

    @TestConfiguration
    static class Config {
        @Bean DriverMapper driverMapper() { return Mappers.getMapper(DriverMapper.class); }
        @Bean TeamMapper teamMapper() { return Mappers.getMapper(TeamMapper.class); }
        @Bean ResultMapper resultMapper() { return Mappers.getMapper(ResultMapper.class); }
        @Bean RaceCloseService raceCloseService() { return mock(RaceCloseService.class); }
    }
}
