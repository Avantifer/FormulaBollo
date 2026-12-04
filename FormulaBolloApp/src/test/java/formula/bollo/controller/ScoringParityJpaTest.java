package formula.bollo.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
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
        ResultService.class, TeamService.class, DriverService.class, StatisticsService.class,
        StatisticsRequestValidator.class, ScoringParityJpaTest.Config.class})
class ScoringParityJpaTest {
    @Autowired EntityManager em;
    @Autowired ResultController results;
    @Autowired TeamController teams;
    @Autowired DriverController drivers;
    @Autowired StatisticsController statistics;

    @Test
    void publishedPointsAgreeAcrossStandingsFichesAndStatisticsAndIgnoreUnfinishedSprints() throws Exception {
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
        // These stored sprint results must remain invisible until their race is finished.
        for (Driver driver : List.of(ana, bea, cris)) persist(new Sprint(null, next, driver, sprintWin));
        Long firstId = first.getId();
        Long secondId = second.getId();
        em.flush();
        em.clear();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(results, teams, drivers, statistics).build();

        ResultActions standings = mvc.perform(get("/results/totalPerDriver").param("season", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(3)));
        ResultActions teamStandings = mvc.perform(get("/teams/withDrivers").param("season", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].totalPoints").value(103))
                .andExpect(jsonPath("$[0].drivers", hasSize(3)));
        ResultActions overview = mvc.perform(get("/statistics/overview").param("season", "2"))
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
            mvc.perform(get("/drivers/infoDriverByName").param("season", "2").param("driverName", names[i]))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.totalPoints").value(totals[i]));
        }
        // Race results and recent-result fiches contain race points only, excluding the 15 sprint points.
        mvc.perform(get("/results/raceByTeams").param("raceId", firstId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].results", hasSize(3)))
                .andExpect(jsonPath("$[0].totalPoints").value(44));
        mvc.perform(get("/results/raceByTeams").param("raceId", secondId.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].totalPoints").value(44));
        mvc.perform(get("/teams/infoTeamByName").param("season", "2").param("teamName", "Bollo"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalPoints").value(103))
                .andExpect(jsonPath("$.last5Results", hasSize(2)))
                .andExpect(jsonPath("$.last5Results[*].totalPoints", contains(44, 44)))
                .andExpect(jsonPath("$.last5Results[0].results", hasSize(3)))
                .andExpect(jsonPath("$.last5Results[1].results", hasSize(3)));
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
