package formula.bollo.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.TeamInfoDTO;
import formula.bollo.model.ResultTeamDTO;
import formula.bollo.service.DriverService;
import formula.bollo.service.ResultService;
import formula.bollo.service.TeamService;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:team-info-batch;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Execution(ExecutionMode.SAME_THREAD)
class TeamInfoBatchQueriesTest {
    @Autowired EntityManager em;
    @Autowired TeamRepository teams;
    @Autowired DriverRepository drivers;
    @Autowired ConstructorRepository constructors;
    @Autowired ResultRepository results;
    @Autowired SprintRepository sprints;
    @Autowired RaceRepository races;
    @Autowired PositionRepository positions;
    @Autowired PenaltyRepository penalties;
    @Autowired ChampionshipRepository championships;

    TeamService service;
    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @BeforeEach
    void createServicesWithRealCalculatorsAndMappers() {
        TeamMapper teamMapper = Mappers.getMapper(TeamMapper.class);
        DriverMapper driverMapper = Mappers.getMapper(DriverMapper.class);
        ResultMapper resultMapper = Mappers.getMapper(ResultMapper.class);
        DriverService driverService = new DriverService(results, championships, penalties, sprints,
                driverMapper, resultMapper,
                new ResultService(results, sprints, resultMapper, driverMapper, races, drivers, positions));
        service = new TeamService(results, sprints, drivers, constructors, teams, teamMapper,
                driverMapper, resultMapper, driverService);
    }

    @Test
    void bulkQueriesFilterCountsAndFetchRelationsIncludingNullPositions() {
        List<Team> seeded = seedSeason(1, 5);
        List<Long> ids = List.of(seeded.get(0).getId(), seeded.get(1).getId(), seeded.get(3).getId());
        seedSeason(2, 5); // same names, excluded by team ids
        em.flush();
        em.clear();

        assertThat(teams.findWithSeasonByIdIn(ids)).hasSize(3).allSatisfy(team -> assertLoaded(team, "season"));
        List<Driver> loaded = drivers.findByTeamIdIn(ids);
        assertThat(loaded).hasSize(5).allSatisfy(driver -> {
            assertThat(ids).contains(driver.getTeam().getId());
            assertLoaded(driver, "season");
            assertLoaded(driver, "team");
        });
        assertThat(constructors.countByTeam(ids)).singleElement().satisfies(row -> {
            assertThat(row[0]).isEqualTo(seeded.getFirst().getId());
            assertThat(((Number) row[1]).intValue()).isEqualTo(2);
        });
        List<Long> driverIds = loaded.stream().map(Driver::getId).toList();
        List<Result> loadedResults = results.findForTeamInfoByDriverIds(driverIds);
        assertThat(loadedResults).hasSize(5).anyMatch(result -> result.getPosition() == null)
                .allSatisfy(result -> {
                    assertThat(driverIds).contains(result.getDriver().getId());
                    assertLoaded(result, "race");
                    assertLoaded(result.getRace(), "season");
                    assertLoaded(result, "position");
                });
        assertThat(sprints.findWithPositionByDriverIds(driverIds)).hasSize(5)
                .anyMatch(sprint -> sprint.getPosition() == null).allSatisfy(sprint -> {
                    assertThat(driverIds).contains(sprint.getDriver().getId());
                    assertLoaded(sprint, "position");
                });
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3 })
    void serviceJsonMatchesSingletonPathForEverySeason(int season) {
        for (int number = 1; number <= 3; number++)
            seedSeason(number, 5);
        em.flush();
        em.clear();
        List<Team> ordered = season == 0 ? teams.findAll() : teams.findBySeason(season);
        List<TeamInfoDTO> expected = service.sumDuplicates(ordered.stream()
                .map(team -> service.getAllInfoTeam(List.of(team))).toList());
        String expectedJson = json.writeValueAsString(expected);
        em.clear();

        List<Team> actualTeams = season == 0 ? teams.findAll() : teams.findBySeason(season);
        assertThat(json.writeValueAsString(service.sumDuplicates(service.getAllInfoTeams(actualTeams))))
                .isEqualTo(expectedJson);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 5 })
    void serviceExecutesEightSelectsRegardlessOfTeamCount(int teamCount) {
        seedSeason(1, teamCount);
        em.flush();
        em.clear();
        Statistics statistics = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        List<TeamInfoDTO> response = service.sumDuplicates(service.getAllInfoTeams(teams.findBySeason(1)));
        json.writeValueAsString(response);

        assertThat(response).hasSize(teamCount);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(8);
        System.out.println("getAllInfoTeams: " + teamCount + " teams, " + statistics.getPrepareStatementCount() + " SELECTs");
    }

    @Test
    void lastResultsKeepDateTiesAndFifteenRowCutoff() {
        Team team = seedSeason(1, 1).getFirst();
        List<Driver> teamDrivers = drivers.findByTeamId(team.getId());
        Position winner = em.createQuery("SELECT p FROM Position p", Position.class).getResultList().getFirst();
        for (int number = 0; number < 8; number++) {
            Race race = persist(new Race(null, "Race " + number, "", "",
                    LocalDateTime.of(2026, 2, 1, 0, 0).plusDays(number / 2), team.getSeason(), 1));
            for (int index = 0; index < teamDrivers.size(); index++)
                persist(new Result(null, race, teamDrivers.get(index),
                        number == 7 || index != 0 ? null : winner, 1, 1));
        }
        em.flush();
        em.clear();
        Team managed = teams.findById(team.getId()).orElseThrow();
        TeamInfoDTO expected = service.getAllInfoTeam(List.of(managed));
        String expectedJson = json.writeValueAsString(expected);
        em.clear();

        TeamInfoDTO actual = service.getAllInfoTeams(List.of(teams.findById(team.getId()).orElseThrow())).getFirst();

        assertThat(json.writeValueAsString(actual)).isEqualTo(expectedJson);
        assertThat(actual.getLast5Results()).hasSize(4);
        assertThat(actual.getLast5Results().stream().mapToInt(race -> race.getResults().size()).sum()).isEqualTo(15);
        assertThat(actual.getLast5Results()).noneMatch(race -> race.getRace().getName().equals("Race 7"));
    }

    @Test
    void singletonCardKeepsAllStatisticsAndResultJson() {
        Team team = cardTeam(1, 2);
        List<Driver> entrants = drivers.findByTeamId(team.getId());
        Race race = cardRace(team, 0);
        Result first = persist(new Result(null, race, entrants.get(0), persist(new Position(null, 1, 25)), 1, 1));
        Result second = persist(new Result(null, race, entrants.get(1), persist(new Position(null, 3, 15)), 0, 0));

        assertCard(List.of(team), 1, 1, 2, 41, 1, 1, 2, 2d,
                List.of(cardResult(race, List.of(second, first), 41, 1, 1)));
    }

    @Test
    void multiSeasonCardLimitsFifteenRowsAcrossAllTeamsBeforeGroupingRaces() {
        Team older = cardTeam(1, 4);
        Team newer = cardTeam(2, 4);
        Position position = persist(new Position(null, 3, 15));
        List<ResultTeamDTO> expected = new ArrayList<>();
        for (Team team : List.of(older, newer)) {
            List<Driver> entrants = drivers.findByTeamId(team.getId());
            for (int number = 0; number < (team == older ? 4 : 2); number++) {
                Race race = cardRace(team, number);
                List<Result> rows = new ArrayList<>();
                for (Driver driver : entrants)
                    rows.addFirst(persist(new Result(null, race, driver, position, 0, 0)));
                if (team == newer || number >= 2) {
                    List<Result> included = team == older && number == 2 ? rows.subList(0, 3) : rows;
                    expected.addFirst(cardResult(race, included, included.size() * 15, 0, 0));
                }
            }
        }

        assertCard(List.of(older, newer), 0, 0, 24, 360, 3, 0, 24, 3d, expected);
    }

    @Test
    void cardExcludesARaceWhereTheWholeTeamRetired() {
        Team team = cardTeam(1, 2);
        Race race = cardRace(team, 0);
        for (Driver driver : drivers.findByTeamId(team.getId()))
            persist(new Result(null, race, driver, null, 0, 0));

        assertCard(List.of(team), 0, 0, 0, 0, null, 0, 0, null, List.of());
    }

    @Test
    void cardIncludesBothCarsWhenOnlyOneFinished() {
        Team team = cardTeam(1, 2);
        List<Driver> entrants = drivers.findByTeamId(team.getId());
        Race race = cardRace(team, 0);
        Result finished = persist(new Result(null, race, entrants.get(0), persist(new Position(null, 1, 25)), 1, 1));
        Result retired = persist(new Result(null, race, entrants.get(1), null, 0, 0));

        assertCard(List.of(team), 1, 1, 1, 26, 1, 1, 1, 1d,
                List.of(cardResult(race, List.of(retired, finished), 26, 1, 1)));
    }

    private Team cardTeam(int number, int driverCount) {
        Season season = persist(new Season(null, "Season " + number, number, 2024 + number));
        Team team = persist(new Team(null, "Same team", "car", "logo", season));
        Constructor title = new Constructor();
        title.setTeam(team);
        persist(title);
        for (int index = 0; index < driverCount; index++)
            persist(new Driver(null, "Driver " + index, index, "", season, team));
        return team;
    }

    @Test
    void finisherIsEvaluatedPerRaceAndTeamEvenWhenSeasonsShareARace() {
        Team retiredTeam = cardTeam(1, 1);
        Team finishedTeam = cardTeam(2, 1);
        Race race = cardRace(finishedTeam, 0);
        persist(new Result(null, race, drivers.findByTeamId(retiredTeam.getId()).getFirst(), null, 0, 0));
        Result finished = persist(new Result(null, race, drivers.findByTeamId(finishedTeam.getId()).getFirst(),
                persist(new Position(null, 1, 25)), 1, 1));

        assertCard(List.of(retiredTeam, finishedTeam), 1, 1, 1, 26, 1, 1, 1, 1d,
                List.of(cardResult(race, List.of(finished), 26, 1, 1)));
    }

    private Race cardRace(Team team, int number) {
        return persist(new Race(null, "Race " + team.getSeason().getNumber() + "/" + number, "", "",
                LocalDateTime.of(2026, team.getSeason().getNumber(), 1, 0, 0).plusDays(number), team.getSeason(), 1));
    }

    private ResultTeamDTO cardResult(Race race, List<Result> rows, int points, int fastlap, int pole) {
        return new ResultTeamDTO(Mappers.getMapper(RaceMapper.class).raceToRaceDTO(race),
                Mappers.getMapper(ResultMapper.class).convertResultsToResultsDTO(rows), points, fastlap, pole);
    }

    private void assertCard(List<Team> input, int poles, int fastlaps, int finished, int points,
            Integer best, int victories, int podiums, Double average, List<ResultTeamDTO> lastResults) {
        TeamInfoDTO expected = new TeamInfoDTO(Mappers.getMapper(TeamMapper.class).teamToTeamDTO(input.getLast()),
                poles, fastlaps, finished, points, input.size(), 0, best, victories, podiums, average, lastResults);
        List<Long> ids = input.stream().map(Team::getId).toList();
        String expectedJson = json.writeValueAsString(expected);
        em.flush();
        em.clear();

        TeamInfoDTO actual = service.getAllInfoTeam(ids.stream().map(id -> teams.findById(id).orElseThrow()).toList());

        assertThat(json.writeValueAsString(actual)).isEqualTo(expectedJson);
    }

    private List<Team> seedSeason(int number, int teamCount) {
        Season season = persist(new Season(null, "Season " + number, number, 2024 + number));
        Race race = persist(new Race(null, "Race", "", "", LocalDateTime.of(2026, number, 1, 0, 0), season, 1));
        Position position = persist(new Position(null, 3, 15));
        SprintPosition sprintPosition = persist(new SprintPosition(null, 2, 6));
        PenaltySeverity severity = persist(new PenaltySeverity(null, "Low"));
        List<Team> seeded = new ArrayList<>();
        for (int kind = 0; kind < teamCount; kind++) {
            Team team = persist(new Team(null, "Team " + kind, "car", "logo", season));
            seeded.add(team);
            if (kind == 0) {
                for (int count = 0; count < 2; count++) {
                    Constructor constructor = new Constructor();
                    constructor.setTeam(team);
                    persist(constructor);
                }
            }
            if (kind == 3)
                continue; // team without drivers
            for (int index = 0; index < (kind == 0 ? 4 : 1); index++) {
                Driver driver = persist(new Driver(null, "Driver " + index, index, "", season, team));
                if (kind == 2)
                    continue; // driver without results or sprints
                persist(new Result(null, race, driver, kind == 1 || index == 1 ? null : position, 1, 1));
                persist(new Sprint(null, race, driver, index == 1 ? null : sprintPosition));
                persist(new Penalty(null, race, driver, "Penalty", severity, season));
                Championship championship = new Championship();
                championship.setDriver(driver);
                persist(championship);
            }
        }
        return seeded;
    }

    private void assertLoaded(Object entity, String attribute) {
        assertThat(em.getEntityManagerFactory().getPersistenceUnitUtil().isLoaded(entity, attribute)).isTrue();
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }
}
