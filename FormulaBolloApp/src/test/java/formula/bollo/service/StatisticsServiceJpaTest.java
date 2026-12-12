package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.hibernate.SessionFactory;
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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.cache.interceptor.KeyGenerator;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.controller.ResultController;
import formula.bollo.config.CacheConfig;
import formula.bollo.controller.SprintController;
import formula.bollo.controller.StatisticsController;
import formula.bollo.controller.StatisticsRequestValidator;
import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.*;
import formula.bollo.repository.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:statistics;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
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
class StatisticsServiceJpaTest {
    @TestConfiguration(proxyBeanMethods = false)
    @EnableCaching
    static class PublicationCacheConfig implements CachingConfigurer {
        @Bean public CacheManager cacheManager() { return new CaffeineCacheManager(Constants.CACHE_STATS); }

        @Override
        public KeyGenerator keyGenerator() {
            return new CacheConfig(new java.util.concurrent.atomic.AtomicLong()).keyGenerator();
        }
    }

    @Autowired EntityManager em;
    @Autowired DriverRepository drivers;
    @Autowired SeasonRepository seasons;
    @Autowired TeamRepository teams;
    @Autowired RaceRepository races;
    @Autowired ResultRepository results;
    @Autowired SprintRepository sprints;
    @Autowired PositionRepository positions;
    @Autowired SprintPositionRepository sprintPositions;
    @Autowired PenaltyRepository penalties;
    @Autowired ChampionshipRepository championships;
    @Autowired ConstructorRepository constructors;

    StatisticsService service;
    DriverService driverService;
    TeamService teamService;
    ResultService resultService;
    final JsonMapper json = JsonMapper.builder().findAndAddModules().build();

    @BeforeEach
    void createServices() {
        DriverMapper driverMapper = Mappers.getMapper(DriverMapper.class);
        TeamMapper teamMapper = Mappers.getMapper(TeamMapper.class);
        ResultMapper resultMapper = Mappers.getMapper(ResultMapper.class);
        resultService = new ResultService(results, sprints, resultMapper, driverMapper, races, drivers, positions);
        driverService = new DriverService(results, championships, penalties, sprints, driverMapper, resultMapper,
                resultService, drivers);
        teamService = new TeamService(results, sprints, drivers, constructors, teamMapper,
                driverMapper, resultMapper, driverService, teams);
        service = new StatisticsService(drivers, teams, races, results, sprints, penalties,
                driverService, teamService);
    }

    @Test
    void publicComparisonsResolveCanonicalNamesInTheRequestedSeason() throws Exception {
        var first = team("First", season(1));
        var second = team("Second", season(2));
        driver("Ana", first);
        driver("Bea", first);
        driver("Cid", second);
        em.flush();
        em.clear();
        var source = mock(StatisticsService.class);
        var controller = new StatisticsController(source, new StatisticsRequestValidator(seasons, drivers));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(get("/statistics/headToHead")
                .param("season", "1").param("a", " ANA ").param("b", "bea"))
                .andExpect(status().isOk());
        verify(source).getHeadToHead(1, "Ana", "Bea");
        mvc.perform(get("/statistics/headToHead")
                .param("season", "1").param("a", "Ana").param("b", "Cid"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/statistics/headToHead")
                .param("season", "0").param("a", " ana ").param("b", "CID"))
                .andExpect(status().isOk());
        verify(source).getHeadToHead(0, "Ana", "Cid");
        verifyNoMoreInteractions(source);
    }

    @Test
    void publicDriverTotalsCheckExistingIdsAndSortThemBeforeLoadingResults() throws Exception {
        var team = team("Team", season(1));
        long ana = driver("Ana", team).getId();
        long bea = driver("Bea", team).getId();
        em.flush();
        em.clear();
        var source = mock(ResultService.class);
        var controller = new ResultController(results, mock(ResultMapper.class),
                source, new StatisticsRequestValidator(seasons, drivers), mock(RaceCloseService.class));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        mvc.perform(post("/results/totalPerSpecificDrivers")
                .param("season", "0").contentType("application/json").content("[" + bea + "," + ana + "]"))
                .andExpect(status().isOk());
        verify(source).getTotalResultsSpecificPerDriver(0, List.of(ana, bea).stream().sorted().toList());
        mvc.perform(post("/results/totalPerSpecificDrivers")
                .param("season", "1").contentType("application/json").content("[" + ana + ",999999]"))
                .andExpect(status().isNotFound());
        verifyNoMoreInteractions(source);
    }

    @ParameterizedTest(name = "DNF fast lap: {0}")
    @ValueSource(strings = {"classification", "specific classification", "driver profile",
            "team ranking", "team profile", "team history",
            "race results by team", "driver evolution", "team evolution", "statistics", "records", "agreement"})
    void dnfFastLapCountsInEveryPublishedPointsOutput(String output) {
        Season season = season(1);
        Team alpha = team("Alpha", season);
        Team beta = team("Beta", season);
        Driver ana = driver("Ana", alpha);
        Driver bea = driver("Bea", alpha);
        Driver cid = driver("Cid", beta);
        Position first = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        Race opening = race(season, 1, 1);
        Race last = race(season, 2, 1);
        result(ana, opening, first, 0, 1);
        result(bea, opening, second, 0, 0);
        result(cid, opening, third, 0, 0);
        result(ana, last, null, 1, 0);
        result(bea, last, first, 0, 1);
        result(cid, last, second, 0, 0);
        flushAndClear();

        // One shared, valid season: Ana 25+1, Bea 18+25, Cid 15+18; Alpha 69.
        switch (output) {
            case "classification" -> assertThat(resultService.getTotalResultsPerDriver(1))
                    .filteredOn(row -> row.getDriver().getName().equals("Ana")).singleElement()
                    .extracting(DriverPointsDTO::getTotalPoints).isEqualTo(26);
            case "specific classification" -> assertThat(resultService.getTotalResultsSpecificPerDriver(1, List.of(ana.getId())))
                    .singleElement().extracting(DriverPointsDTO::getTotalPoints).isEqualTo(26);
            case "driver profile" -> assertThat(driverService.getAllInfoDriver(List.of(ana)).getTotalPoints()).isEqualTo(26);
            case "team ranking" -> {
                TeamWithDriversDTO ranking = teamService.getTeamWithDriversDTO(List.of(ana, bea)).getFirst();
                org.junit.jupiter.api.Assertions.assertAll(
                        () -> assertThat(ranking.getTotalPoints()).isEqualTo(69),
                        () -> assertThat(ranking.getDrivers().get(1).getTotalPoints()).isEqualTo(26),
                        () -> assertThat(ranking.getDrivers().get(0).getTotalPoints()).isEqualTo(43));
            }
            case "team profile" -> assertThat(teamService.getAllInfoTeam(List.of(alpha)).getTotalPoints()).isEqualTo(69);
            case "team history" -> {
                TeamInfoDTO info = teamService.getAllInfoTeam(List.of(alpha));
                assertThat(info.getLast5Results()).extracting(ResultTeamDTO::getTotalPoints).containsExactly(26, 43);
                assertThat(info.getLast5Results().getFirst().getHasFastLap()).isEqualTo(1);
            }
            case "race results by team" -> {
                ResultMapper mapper = Mappers.getMapper(ResultMapper.class);
                var raceTeams = resultService.orderResultsByPointsByTeams(
                        mapper.convertResultsToResultsDTO(results.findByRaceId(last.getId().intValue())));
                assertThat(raceTeams).filteredOn(row -> row.getResults().getFirst().getDriver().getTeam().getName().equals("Alpha"))
                        .singleElement().satisfies(row -> {
                            assertThat(row.getTotalPoints()).isEqualTo(26);
                            assertThat(row.getHasFastLap()).isEqualTo(1);
                            assertThat(row.getResults()).filteredOn(r -> r.getPosition() == null)
                                    .singleElement().extracting(ResultDTO::getFastlap).isEqualTo(1);
                        });
            }
            case "driver evolution" -> assertThat(service.getOverview(1).getDriverEvolution().getSeries())
                    .filteredOn(row -> row.getDriver().getName().equals("Ana")).singleElement()
                    .satisfies(row -> assertThat(row.getCumulative()).containsExactly(25, 26));
            case "team evolution" -> assertThat(service.getOverview(1).getTeamEvolution().getSeries())
                    .filteredOn(row -> row.getTeam().getName().equals("Alpha")).singleElement()
                    .satisfies(row -> assertThat(row.getCumulative()).containsExactly(43, 69));
            case "statistics" -> {
                StatisticsOverviewDTO overview = service.getOverview(1);
                org.junit.jupiter.api.Assertions.assertAll(
                        () -> assertThat(driver(overview, "Ana").getTotalPoints()).isEqualTo(26),
                        () -> assertThat(driver(overview, "Ana").getPointsBySeason()).containsEntry(1, 26),
                        () -> assertThat(team(overview, "Alpha").getTotalPoints()).isEqualTo(69),
                        () -> assertThat(team(overview, "Alpha").getPointsBySeason()).containsEntry(1, 69),
                        () -> assertThat(service.getHeadToHead(1, "Ana", "Bea").getPointsA()).isEqualTo(26));
            }
            case "records" -> {
                StatisticsRecordsDTO records = service.getRecords();
                org.junit.jupiter.api.Assertions.assertAll(
                        () -> assertThat(board(records.getDriverRecords(), "points").getRanking())
                                .filteredOn(row -> row.getDriver().getName().equals("Ana")).singleElement()
                                .extracting(row -> row.getValue().intValue()).isEqualTo(26),
                        () -> assertThat(board(records.getTeamRecords(), "teamPoints").getValue().intValue()).isEqualTo(69));
            }
            case "agreement" -> {
                ResultMapper mapper = Mappers.getMapper(ResultMapper.class);
                int raceTotal = List.of(opening, last).stream().mapToInt(r -> resultService.orderResultsByPointsByTeams(
                        mapper.convertResultsToResultsDTO(results.findByRaceId(r.getId().intValue()))).stream()
                        .filter(row -> row.getResults().getFirst().getDriver().getTeam().getId().equals(alpha.getId()))
                        .mapToInt(ResultTeamDTO::getTotalPoints).sum()).sum();
                StatisticsOverviewDTO overview = service.getOverview(1);
                var profiles = teamService.getAllInfoTeam(List.of(alpha));
                Map<String, Integer> published = new java.util.LinkedHashMap<>();
                published.put("race results by team", raceTotal);
                published.put("classification", resultService.getTotalResultsSpecificPerDriver(1, List.of(ana.getId(), bea.getId()))
                        .stream().mapToInt(DriverPointsDTO::getTotalPoints).sum());
                published.put("driver profiles", java.util.stream.Stream.of(ana, bea)
                        .mapToInt(row -> driverService.getAllInfoDriver(List.of(row)).getTotalPoints()).sum());
                published.put("team ranking", teamService.getTeamWithDriversDTO(List.of(ana, bea)).getFirst().getTotalPoints());
                published.put("team profile", profiles.getTotalPoints());
                published.put("team history", profiles.getLast5Results().stream().mapToInt(ResultTeamDTO::getTotalPoints).sum());
                published.put("statistics", team(overview, "Alpha").getTotalPoints());
                published.put("driver evolution", overview.getDriverEvolution().getSeries().stream()
                        .filter(row -> row.getDriver().getTeam().getId().equals(alpha.getId()))
                        .mapToInt(row -> row.getCumulative().getLast()).sum());
                published.put("team evolution", overview.getTeamEvolution().getSeries().stream()
                        .filter(row -> row.getTeam().getId().equals(alpha.getId())).findFirst().orElseThrow().getCumulative().getLast());
                org.junit.jupiter.api.Assertions.assertAll(published.entrySet().stream().map(entry ->
                        () -> assertThat(entry.getValue()).as(entry.getKey()).isEqualTo(69)));
            }
            default -> throw new AssertionError(output);
        }
    }

    @Test
    void teamRaceHistoryAlsoIncludesFastLapOfAFinisher() {
        Season season = season(1);
        Team team = team("Team", season);
        Race race = race(season, 1, 1);
        result(driver("Ana", team), race, position(1, 25), 1, 1);
        result(driver("Bea", team), race, position(2, 18), 0, 0);
        flushAndClear();
        assertThat(teamService.getAllInfoTeam(List.of(team)).getLast5Results())
                .singleElement().extracting(ResultTeamDTO::getTotalPoints).isEqualTo(44);
    }

    @Test
    void positionChangeArrowsSubtractTheDnfFastLapForDriversAndTeams() {
        Season season = season(1);
        Team alpha = team("Alpha", season);
        Team beta = team("Beta", season);
        Driver ana = driver("Ana", alpha);
        Driver bea = driver("Bea", beta);
        Race last = race(season, 2, 1);
        Race opening = race(season, 1, 1);
        result(ana, opening, position(3, 25), 0, 0);
        result(bea, opening, position(4, 26), 0, 0);
        result(ana, last, null, 1, 0);
        result(bea, last, position(15, 0), 0, 0);
        flushAndClear();
        TeamMapper teamMapper = Mappers.getMapper(TeamMapper.class);
        // Both have 26 now; before the DNF bonus Ana/Alpha had 25 and Bea/Beta 26.
        List<DriverPointsDTO> standings = resultService.getTotalResultsPerDriver(1);
        DriverPointsDTO a = standings.stream().filter(entry -> entry.getDriver().getId().equals(ana.getId())).findFirst().orElseThrow();
        DriverPointsDTO b = standings.stream().filter(entry -> entry.getDriver().getId().equals(bea.getId())).findFirst().orElseThrow();
        assertThat(a.getTotalPoints()).isEqualTo(26);
        assertThat(b.getTotalPoints()).isEqualTo(26);
        TeamWithDriversDTO ta = new TeamWithDriversDTO(teamMapper.teamToTeamDTO(alpha), List.of(a), 26,
                formula.bollo.enums.PositionChange.SAME, 0);
        TeamWithDriversDTO tb = new TeamWithDriversDTO(teamMapper.teamToTeamDTO(beta), List.of(b), 26,
                formula.bollo.enums.PositionChange.SAME, 0);
        teamService.getOverallTeamPositionChanges(List.of(ta, tb), last.getId().intValue());
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(a.getPositionChange()).isEqualTo(formula.bollo.enums.PositionChange.ADVANCED),
                () -> assertThat(a.getPositionChangeAmount()).isEqualTo(1),
                () -> assertThat(b.getPositionChange()).isEqualTo(formula.bollo.enums.PositionChange.SAME),
                () -> assertThat(b.getPositionChangeAmount()).isZero(),
                () -> assertThat(ta.getPositionChange()).isEqualTo(a.getPositionChange()),
                () -> assertThat(ta.getPositionChangeAmount()).isEqualTo(1),
                () -> assertThat(tb.getPositionChange()).isEqualTo(b.getPositionChange()),
                () -> assertThat(tb.getPositionChangeAmount()).isZero());
    }

    @Test
    void referenceDriversMatchDataJsonIncludingRobeDuplicates() throws Exception {
        JsonNode fixture;
        try (InputStream input = getClass().getResourceAsStream("/statistics/reference-drivers.json")) {
            fixture = json.readTree(input);
        }
        loadReference(fixture);
        flushAndClear();

        StatisticsOverviewDTO overview = service.getOverview(0);
        for (JsonNode expected : fixture.get("expected")) {
            DriverStatsDTO actual = driver(overview, expected.get("name").asText());
            JsonNode actualJson = json.valueToTree(actual);
            for (String field : List.of("races", "dnfs", "poleWins", "hatTricks", "podiumStreak", "posStd")) {
                assertThat(actualJson.get(field)).as(actual.getDriver().getName() + "." + field)
                        .isEqualTo(expected.get(field));
            }
            assertThat(actualJson.get("positionDistribution")).isEqualTo(expected.get("posDist"));
            assertThat(actual.getPenaltiesBy().getWarning()).isEqualTo(expected.get("penaltiesBy").get("Aviso").asInt());
            assertThat(actual.getPenaltiesBy().getMinor()).isEqualTo(expected.get("penaltiesBy").get("Leve").asInt());
            assertThat(actual.getPenaltiesBy().getSerious()).isEqualTo(expected.get("penaltiesBy").get("Grave").asInt());
            assertThat(java.util.Arrays.stream(actual.getPositionDistribution()).sum()).isEqualTo(actual.getRaces());
        }
        DriverStatsDTO smoking = driver(overview, "SmokingWeed");
        assertThat(Math.round(1000d * smoking.getDnfs() / smoking.getRaces()) / 1000d).isEqualTo(0.132);
        assertThat(driver(overview, "Robe").getRaces()).isEqualTo(68);
        assertMatchesFiche(0, overview);
        assertThat(overview.getDriverEvolution().getSeries()).allSatisfy(series -> {
            DriverStatsDTO stats = driver(overview, series.getDriver().getName());
            assertThat(series.getCumulative().getLast()).isEqualTo(stats.getTotalPoints());
            assertThat(stats.getPointsBySeason().values().stream().mapToInt(Integer::intValue).sum())
                    .isEqualTo(stats.getTotalPoints());
        });
    }

    @Test
    void streaksCrossSeasonsFollowDatesAndIdsAndIgnoreMissingRows() {
        Season first = season(1);
        Season second = season(2);
        Driver old = driver("Ana", team("Team", first));
        Driver latest = driver("Ana", team("Team", second));
        Position winner = position(1, 25);
        Position secondPlace = position(2, 18);
        Race laterId = race(second, 3, 1);
        Race earlier = race(first, 1, 1);
        Race dateTie = persist(new Race(null, "Date tie", "", "", laterId.getDateStart(), second, 1));
        Race missing = race(first, 2, 1);
        Race dnf = race(second, 4, 1);
        Race last = race(first, 5, 1);
        result(latest, laterId, winner, 1, 1);
        result(old, earlier, winner, 0, 1);
        result(latest, dateTie, secondPlace, 0, 0);
        result(latest, dnf, null, 0, 0);
        result(old, last, secondPlace, 0, 0);
        flushAndClear();

        StatisticsOverviewDTO overview = service.getOverview(0);
        DriverStatsDTO stats = driver(overview, "Ana");
        assertThat(stats.getDriver().getSeason().getNumber()).isEqualTo(2);
        assertThat(stats.getPodiumStreak()).isEqualTo(3);
        assertThat(stats.getPoleWins()).isEqualTo(2);
        assertThat(stats.getHatTricks()).isEqualTo(1);
        assertThat(stats.getPosStd()).isNull();
        assertThat(stats.getPositionDistribution()).startsWith(2, 2);
        assertThat(stats.getPositionDistribution()[20]).isEqualTo(1);
        assertThat(overview.getDriverEvolution().getRaces()).extracting(StatisticsRaceDTO::getId)
                .containsExactly(earlier.getId(), missing.getId(), laterId.getId(), dateTie.getId(),
                        dnf.getId(), last.getId());
        assertThat(overview.getDriverEvolution().getSeries().getFirst().getCumulative())
                .containsExactly(25, 25, 51, 69, 69, 87);
        assertThat(overview.getSummary().getPoleWinRate()).isEqualTo(100.0);
        assertThat(overview.getSummary().getDnfRate()).isEqualTo(0.2);
        assertThat(overview.getSummary().getMargin()).isZero();
    }

    @Test
    void deduplicationPrefersFinishThenSeasonTeamFrequencyThenId() {
        Season season = season(3);
        Team ferrari = team("Ferrari", season);
        Team sauber = team("Kick Sauber", season);
        Driver placeholder = driver("Robe", ferrari);
        Driver actual = driver("Robe", sauber);
        Driver tiedFirst = driver("Tie", ferrari);
        Driver tiedSecond = driver("Tie", sauber);
        Position winner = position(1, 25);
        Race one = race(season, 1, 1);
        Race two = race(season, 2, 1);
        Race three = race(season, 3, 1);
        result(placeholder, one, null, 0, 1);
        result(actual, one, winner, 1, 1);
        result(placeholder, two, null, 0, 0);
        result(actual, two, null, 0, 0);
        result(actual, three, null, 0, 0);
        result(tiedFirst, three, null, 0, 0);
        result(tiedSecond, three, null, 0, 0);
        flushAndClear();

        StatisticsOverviewDTO overview = service.getOverview(3);
        DriverStatsDTO robe = driver(overview, "Robe");
        assertThat(robe.getRaces()).isEqualTo(3);
        assertThat(robe.getDnfs()).isEqualTo(2);
        assertThat(robe.getPoles()).isEqualTo(2);
        assertThat(robe.getPoleWins()).isEqualTo(1);
        assertThat(robe.getHatTricks()).isEqualTo(1);
        assertThat(team(overview, "Ferrari").getRaces()).isEqualTo(1);
        assertThat(team(overview, "Kick Sauber").getRaces()).isEqualTo(3);
        assertThat(overview.getSummary().getPoleWinRate()).isEqualTo(100.0);
        assertThat(overview.getSummary().getDnfRate()).isEqualTo(0.75);
        assertThat(overview.getTeamEvolution().getSeries()).filteredOn(s -> s.getTeam().getName().equals("Ferrari"))
                .singleElement().satisfies(s -> assertThat(s.getCumulative()).containsExactly(0, 0, 0));
        assertMatchesFiche(3, overview);
    }

    @Test
    void duelsDoublePointsAndPodiumsUseTheTwoMostFrequentTeammates() {
        Season season = season(1);
        Team team = team("Team", season);
        Driver a = driver("Ana", team);
        Driver b = driver("Bea", team);
        Driver reserve = driver("Zoe", team);
        Position winner = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        Position fifth = position(5, 0);
        Position[] aPositions = {winner, null, null, second, fifth, winner};
        Position[] bPositions = {second, third, null, second, null};
        for (int index = 0; index < 6; index++) {
            Race race = race(season, index + 1, 1);
            result(a, race, aPositions[index], 0, 0);
            if (index < 5)
                result(b, race, bPositions[index], 0, 0);
            else
                result(reserve, race, third, 0, 0);
        }
        flushAndClear();

        TeamStatsDTO stats = service.getOverview(1).getTeams().getFirst();
        assertThat(stats.getRaces()).isEqualTo(12);
        assertThat(stats.getDnfs()).isEqualTo(4);
        assertThat(stats.getDoublePoints()).isEqualTo(3);
        assertThat(stats.getDoublePodiums()).isEqualTo(3);
        assertThat(stats.getDrivers()).extracting(TeamDriverStatsDTO::getName).containsExactly("Ana", "Bea");
        assertThat(stats.getDrivers()).extracting(TeamDriverStatsDTO::getPoints).containsExactly(68, 51);
        assertThat(stats.getDuels()).singleElement().satisfies(duel -> {
            assertThat(duel.getA()).isEqualTo("Ana");
            assertThat(duel.getB()).isEqualTo("Bea");
            assertThat(duel.getAAhead()).isEqualTo(2);
            assertThat(duel.getBAhead()).isEqualTo(1);
            assertThat(duel.getTied()).isEqualTo(1);
            assertThat(duel.getSeason()).isEqualTo(1);
        });
        assertThat(stats.getPointsShare()).isEqualTo(100.0);
    }

    @Test
    void populationDeviationRequiresEightFinishes() {
        Season season = season(1);
        Driver a = driver("Ana", team("Team", season));
        for (int index = 1; index <= 7; index++)
            result(a, race(season, index, 1), position(index, 0), 0, 0);
        flushAndClear();
        assertThat(service.getOverview(1).getDrivers().getFirst().getPosStd()).isNull();
        Driver managed = drivers.findById(a.getId()).orElseThrow();
        result(managed, race(managed.getSeason(), 8, 1), position(8, 0), 0, 0);
        flushAndClear();
        assertThat(service.getOverview(1).getDrivers().getFirst().getPosStd()).isEqualTo(2.3);
    }

    @Test
    void evolutionIncludesSprintsAndCountedRacesAndAllDriversOrderedByPointsWithNameTies() {
        Season season = season(1);
        Team alpha = team("Alpha", season);
        Team beta = team("Beta", season);
        Race first = race(season, 1, 1);
        Race second = race(season, 2, 1);
        race(season, 3, 0);
        Position position = position(1, 25);
        SprintPosition sprintPosition = persist(new SprintPosition(null, 1, 8));
        for (int index = 0; index < 10; index++) {
            Driver driver = driver("Driver " + index, index % 2 == 0 ? alpha : beta);
            result(driver, first, position, 0, 0);
            result(driver, second, index == 9 ? null : position, index == 9 ? 1 : 0, 0);
            if (index == 0)
                persist(new Sprint(null, first, driver, sprintPosition));
        }
        flushAndClear();

        StatisticsOverviewDTO overview = service.getOverview(1);
        assertThat(overview.getSummary().getRaceCount()).isEqualTo(3);
        assertThat(overview.getSummary().getFinishedRaces()).isEqualTo(2);
        assertThat(overview.getSummary().getDistinctWinners()).isEqualTo(10);
        assertThat(overview.getSummary().getPoleWinRate()).isNull();
        assertThat(overview.getSummary().getDnfRate()).isEqualTo(0.05);
        assertThat(overview.getSummary().getMargin()).isEqualTo(8);
        assertThat(overview.getDrivers()).extracting(dto -> dto.getDriver().getName())
                .containsExactly("Driver 0", "Driver 1", "Driver 2", "Driver 3", "Driver 4",
                        "Driver 5", "Driver 6", "Driver 7", "Driver 8", "Driver 9");
        assertThat(overview.getDriverEvolution().getSeries()).extracting(series -> series.getDriver().getName())
                .containsExactly("Driver 0", "Driver 1", "Driver 2", "Driver 3", "Driver 4",
                        "Driver 5", "Driver 6", "Driver 7", "Driver 8", "Driver 9");
        assertThat(overview.getDriverEvolution().getSeries().getFirst().getCumulative()).containsExactly(33, 58);
        assertThat(overview.getDriverEvolution().getSeries()).filteredOn(series -> series.getDriver().getName().equals("Driver 9"))
                .singleElement().satisfies(series -> assertThat(series.getCumulative()).containsExactly(25, 26));
        assertThat(overview.getDriverEvolution().getSeries()).allSatisfy(series ->
                assertThat(series.getCumulative().getLast()).isEqualTo(driver(overview, series.getDriver().getName()).getTotalPoints()));
        assertThat(overview.getTeamEvolution().getSeries()).hasSize(2).allSatisfy(series ->
                assertThat(series.getCumulative().getLast()).isEqualTo(team(overview, series.getTeam().getName()).getTotalPoints()));
        assertThat(overview.getTeams().stream().mapToDouble(TeamStatsDTO::getPointsShare).sum()).isCloseTo(100d,
                org.assertj.core.data.Offset.offset(0.1));
        assertThat(overview.getTeams().getFirst().getPointsBySeason()).containsEntry(1, 258);
    }

    @Test
    void missingSeasonReturnsEmptyCollectionsAndZeroSummary() {
        seedTeams(1);
        flushAndClear();
        StatisticsOverviewDTO overview = service.getOverview(99);
        assertThat(overview.getSeason()).isEqualTo(99);
        assertThat(overview.getDrivers()).isEmpty();
        assertThat(overview.getTeams()).isEmpty();
        assertThat(overview.getDriverEvolution().getRaces()).isEmpty();
        assertThat(overview.getDriverEvolution().getSeries()).isEmpty();
        assertThat(overview.getTeamEvolution().getSeries()).isEmpty();
        assertThat(overview.getSummary()).isEqualTo(new StatisticsSummaryDTO(0, 0, 0, null, 0, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void overviewExcludesResultsUntilTheRaceIsClosed(int scope) {
        Season season = season(3);
        Driver ana = driver("Ana", team("Alpha", season));
        Driver bea = driver("Bea", team("Beta", season));
        Race opening = race(season, 1, 1);
        Race pending = race(season, 2, 0);
        Position win = position(1, 25);
        result(ana, opening, win, 1, 0);
        result(bea, opening, position(2, 18), 0, 1);
        result(bea, pending, win, 1, 1);
        result(ana, pending, null, 0, 0);
        flushAndClear();

        for (int finished : new int[]{0, 2}) {
            races.findById(pending.getId()).orElseThrow().setFinished(finished);
            flushAndClear();
            StatisticsOverviewDTO overview = service.getOverview(scope);
            org.junit.jupiter.api.Assertions.assertAll("finished=" + finished,
                    () -> assertThat(overview.getDrivers()).extracting(dto -> dto.getDriver().getName(),
                            DriverStatsDTO::getTotalPoints, DriverStatsDTO::getVictories, DriverStatsDTO::getPoles,
                            DriverStatsDTO::getFastlaps, DriverStatsDTO::getPodiums,
                            DriverStatsDTO::getRacesFinished, DriverStatsDTO::getAveragePosition)
                            .containsExactly(tuple("Ana", 26, 1, 0, 1, 1, 1, 1.0),
                                    tuple("Bea", 18, 0, 1, 0, 1, 1, 2.0)),
                    () -> assertThat(overview.getTeams()).extracting(dto -> dto.getTeam().getName(),
                            TeamStatsDTO::getTotalPoints, TeamStatsDTO::getVictories, TeamStatsDTO::getPoles,
                            TeamStatsDTO::getFastlaps, TeamStatsDTO::getPodiums,
                            TeamStatsDTO::getRacesFinished, TeamStatsDTO::getAveragePosition)
                            .containsExactly(tuple("Alpha", 26, 1, 0, 1, 1, 1, 1.0),
                                    tuple("Beta", 18, 0, 1, 0, 1, 1, 2.0)),
                    () -> assertThat(overview.getDrivers()).allSatisfy(dto -> {
                        assertThat(dto.getRaces()).isEqualTo(1);
                        assertThat(dto.getDnfs()).isZero();
                        assertThat(dto.getPoleWins()).isZero();
                        assertThat(dto.getPositionDistribution()[0]).isEqualTo(dto.getVictories());
                        assertThat(dto.getPositionDistribution()[20]).isZero();
                        assertThat(dto.getPointsBySeason()).containsOnly(Map.entry(3, dto.getTotalPoints()));
                    }),
                    () -> assertThat(overview.getTeams()).allSatisfy(dto -> {
                        assertThat(dto.getRaces()).isEqualTo(1);
                        assertThat(dto.getDnfs()).isZero();
                        assertThat(dto.getPointsBySeason()).containsOnly(Map.entry(3, dto.getTotalPoints()));
                    }),
                    () -> assertThat(overview.getSummary().getDistinctWinners()).isEqualTo(1),
                    () -> assertThat(overview.getSummary().getDnfRate()).isZero(),
                    () -> assertThat(overview.getSummary().getPoleWinRate()).isEqualTo(0.0),
                    () -> assertThat(overview.getSummary().getMargin()).isEqualTo(8),
                    () -> assertThat(overview.getSummary().getRaceCount()).isEqualTo(2),
                    () -> assertThat(overview.getSummary().getFinishedRaces()).isEqualTo(1),
                    () -> assertThat(overview.getDriverEvolution().getRaces()).extracting(StatisticsRaceDTO::getId)
                            .containsExactly(opening.getId()),
                    () -> assertThat(overview.getTeamEvolution().getRaces()).extracting(StatisticsRaceDTO::getId)
                            .containsExactly(opening.getId()),
                    () -> assertThat(overview.getDriverEvolution().getSeries()).hasSize(2).allSatisfy(series ->
                            assertThat(series.getCumulative()).containsExactly(
                                    driver(overview, series.getDriver().getName()).getTotalPoints())),
                    () -> assertThat(overview.getTeamEvolution().getSeries()).hasSize(2).allSatisfy(series ->
                            assertThat(series.getCumulative()).containsExactly(
                                    team(overview, series.getTeam().getName()).getTotalPoints())));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void sprintPointsArePublishedOnlyWhileTheRaceIsClosed(int scope) {
        Season season = season(3);
        Team alpha = team("Alpha", season);
        Team beta = team("Beta", season);
        Driver ana = driver("Ana", alpha);
        Driver bea = driver("Bea", beta);
        Race opening = race(season, 1, 1);
        Race pending = race(season, 2, 0);
        result(ana, opening, position(1, 25), 0, 0);
        result(bea, opening, position(2, 18), 0, 0);
        Position noPoints = position(4, 0);
        result(ana, pending, noPoints, 0, 0);
        result(bea, pending, noPoints, 0, 0);
        persist(new Sprint(null, pending, ana, persist(new SprintPosition(null, 1, 8))));
        flushAndClear();

        for (int finished : new int[]{0, 1, 0, 2}) {
            races.findById(pending.getId()).orElseThrow().setFinished(finished);
            flushAndClear();
            int points = finished == 1 ? 33 : 25;
            List<Integer> evolution = finished == 1 ? List.of(25, 33) : List.of(25);
            var overview = service.getOverview(scope);
            var records = service.getRecords();
            org.junit.jupiter.api.Assertions.assertAll("finished=" + finished,
                    () -> assertThat(resultService.getTotalResultsPerDriver(scope))
                            .filteredOn(dto -> dto.getDriver().getName().equals("Ana")).singleElement()
                            .extracting(DriverPointsDTO::getTotalPoints).isEqualTo(points),
                    () -> assertThat(resultService.getTotalResultsSpecificPerDriver(scope, List.of(ana.getId())))
                            .singleElement().extracting(DriverPointsDTO::getTotalPoints).isEqualTo(points),
                    () -> assertThat(resultService.getTotalResultsPerDriver(scope))
                            .filteredOn(dto -> dto.getDriver().getName().equals("Ana")).singleElement()
                            .extracting(DriverPointsDTO::getPositionChange).isEqualTo(formula.bollo.enums.PositionChange.SAME),
                    () -> assertThat(driverService.getAllInfoDriver(List.of(ana)).getTotalPoints()).isEqualTo(points),
                    () -> assertThat(teamService.getTeamWithDriversDTO(List.of(ana, bea)))
                            .filteredOn(dto -> dto.getTeam().getName().equals("Alpha")).singleElement()
                            .extracting(TeamWithDriversDTO::getTotalPoints).isEqualTo(points),
                    () -> assertThat(teamService.getTeamWithDriversDTO(List.of(ana, bea)))
                            .filteredOn(dto -> dto.getTeam().getName().equals("Alpha")).singleElement()
                            .extracting(TeamWithDriversDTO::getPositionChange).isEqualTo(formula.bollo.enums.PositionChange.SAME),
                    () -> assertThat(teamService.getAllInfoTeam(List.of(alpha)).getTotalPoints()).isEqualTo(points),
                    () -> assertThat(driver(overview, "Ana").getTotalPoints()).isEqualTo(points),
                    () -> assertThat(team(overview, "Alpha").getTotalPoints()).isEqualTo(points),
                    () -> assertThat(overview.getSummary().getMargin()).isEqualTo(points - 18),
                    () -> assertThat(overview.getDriverEvolution().getSeries())
                            .filteredOn(dto -> dto.getDriver().getName().equals("Ana")).singleElement()
                            .satisfies(dto -> assertThat(dto.getCumulative()).isEqualTo(evolution)),
                    () -> assertThat(overview.getTeamEvolution().getSeries())
                            .filteredOn(dto -> dto.getTeam().getName().equals("Alpha")).singleElement()
                            .satisfies(dto -> assertThat(dto.getCumulative()).isEqualTo(evolution)),
                    () -> assertThat(service.getHeadToHead(season.getNumber(), "Ana", "Bea").getPointsA()).isEqualTo(points),
                    () -> assertThat(board(records.getDriverRecords(), "points").getRanking())
                            .filteredOn(dto -> dto.getDriver().getName().equals("Ana")).singleElement()
                            .extracting(dto -> dto.getValue().intValue()).isEqualTo(points),
                    () -> assertThat(board(records.getTeamRecords(), "teamPoints").getValue().intValue()).isEqualTo(points),
                    () -> assertThat(sprints.findByRaceId(pending.getId().intValue())).hasSize(1));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void countableSprintsDoNotNeedRaceResultsForDriverOrTeamTotals(int scope) {
        Season season = season(3);
        Team team = team("Alpha", season);
        Driver ana = driver("Ana", team);
        persist(new Sprint(null, race(season, 1, 1), ana, persist(new SprintPosition(null, 1, 8))));
        flushAndClear();

        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(resultService.getTotalResultsPerDriver(scope)).singleElement()
                        .extracting(DriverPointsDTO::getTotalPoints).isEqualTo(8),
                () -> assertThat(resultService.getTotalResultsSpecificPerDriver(scope, List.of(ana.getId())))
                        .singleElement().extracting(DriverPointsDTO::getTotalPoints).isEqualTo(8),
                () -> assertThat(teamService.getTeamWithDriversDTO(List.of(ana))).singleElement()
                        .extracting(TeamWithDriversDTO::getTotalPoints).isEqualTo(8),
                () -> assertThat(teamService.getAllInfoTeam(List.of(team)).getTotalPoints()).isEqualTo(8),
                () -> assertThat(driver(service.getOverview(scope), "Ana").getTotalPoints()).isEqualTo(8),
                () -> assertThat(team(service.getOverview(scope), "Alpha").getTotalPoints()).isEqualTo(8));
    }

    @Test
    void closingAndReopeningEvictsCachedSprintFiguresAndPreservesAdminAccess() {
        Season season = season(3);
        Team alpha = team("Alpha", season);
        Driver ana = driver("Ana", alpha);
        Race pending = race(season, 1, 0);
        Result result = result(ana, pending, position(1, 25), 0, 0);
        persist(new Sprint(null, pending, ana, persist(new SprintPosition(null, 1, 8))));
        flushAndClear();
        var versions = new ResultsVersionService(races, results, sprints);
        var sprintMapper = Mappers.getMapper(SprintMapper.class);
        var sprintService = new SprintService(sprints, sprintMapper, versions, races, drivers, sprintPositions);
        var controller = new SprintController(sprints, sprintMapper, sprintService);
        var adminRows = controller.getSprintsPerRace(pending.getId().intValue(), new MockHttpServletResponse());
        assertThat(adminRows).hasSize(1);
        assertThat(sprintService.saveSprints(adminRows, versions.current(pending.getId().intValue(), true))
                .getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(controller.getSprintsPerRace(pending.getId().intValue(), new MockHttpServletResponse())).hasSize(1);

        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(PublicationCacheConfig.class);
            context.registerBean(ResultService.class, () -> resultService);
            context.registerBean(StatisticsService.class, () -> service);
            context.registerBean(RaceService.class, () -> new RaceService(seasons, races,
                    Mappers.getMapper(SeasonMapper.class), Mappers.getMapper(RaceMapper.class)));
            context.refresh();
            var cachedResults = context.getBean(ResultService.class);
            var cachedStats = context.getBean(StatisticsService.class);
            var raceWriter = context.getBean(RaceService.class);
            var prices = mock(FantasyPriceService.class);
            when(prices.saveDriverTeamPrices(eq(pending.getId().intValue()), anyMap())).thenReturn(ResponseEntity.ok("OK"));
            var fantasyPoints = mock(FantasyPointsService.class);
            when(fantasyPoints.saveDriverTeamPoints(eq(pending.getId().intValue()), anyMap())).thenReturn(ResponseEntity.ok("OK"));
            var close = new RaceCloseService(cachedResults, raceWriter, fantasyPoints, prices, em, versions, false);
            var initial = cachedResults.getTotalResultsPerDriver(3);
            var initialOverview = cachedStats.getOverview(3);
            var initialRecords = cachedStats.getRecords();
            assertThat(initial).singleElement().extracting(DriverPointsDTO::getTotalPoints).isEqualTo(25);
            assertThat(cachedStats.getOverview(3)).isSameAs(initialOverview);
            assertThat(cachedStats.getRecords()).isSameAs(initialRecords);
            var request = new RaceCloseDTO(Mappers.getMapper(RaceMapper.class).raceToRaceDTO(pending),
                    Mappers.getMapper(ResultMapper.class).convertResultsToResultsDTO(List.of(result)));

            assertThat(close.closeRace(request, versions.current(pending.getId().intValue(), false))
                    .getStatusCode().is2xxSuccessful()).isTrue();
            assertThat(cachedResults.getTotalResultsPerDriver(3)).isNotSameAs(initial)
                    .singleElement().extracting(DriverPointsDTO::getTotalPoints).isEqualTo(33);
            assertThat(cachedStats.getOverview(3)).isNotSameAs(initialOverview);
            assertThat(cachedStats.getOverview(3).getDriverEvolution().getSeries()).singleElement()
                    .satisfies(dto -> assertThat(dto.getCumulative()).containsExactly(33));
            assertThat(board(cachedStats.getRecords().getDriverRecords(), "points").getValue().intValue()).isEqualTo(33);

            assertThat(close.reopenRace(pending.getId().intValue()).getStatusCode().is2xxSuccessful()).isTrue();
            flushAndClear();
            assertThat(cachedResults.getTotalResultsPerDriver(3)).isEmpty();
            assertThat(cachedStats.getOverview(3).getDriverEvolution().getRaces()).isEmpty();
            assertThat(driver(cachedStats.getOverview(3), "Ana").getTotalPoints()).isZero();
            assertThat(cachedStats.getRecords().getDriverRecords()).noneMatch(dto -> dto.getKey().equals("points"));
            assertThat(controller.getSprintsPerRace(pending.getId().intValue(), new MockHttpServletResponse())).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void vacanciesAreNotParticipationsInOverviewOrTeamReliability(int scope) {
        Season season = season(3);
        Team alpha = team("Alpha", season);
        Team empty = team("Empty", season);
        Driver ana = driver("Ana", alpha);
        Driver vacancy = driver("VaCaNtE12", alpha);
        Driver emptySeat = driver("Vacante", empty);
        Race first = race(season, 1, 1);
        Race last = race(season, 2, 1);
        Position position = position(1, 25);
        result(ana, first, position, 0, 0);
        result(ana, last, null, 0, 0);
        result(vacancy, first, null, 0, 0);
        result(vacancy, last, position, 0, 0);
        result(emptySeat, first, null, 0, 0);
        flushAndClear();

        var overview = service.getOverview(scope);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(overview.getSummary().getDnfRate()).isEqualTo(0.5),
                () -> assertThat(team(overview, "Alpha").getRaces()).isEqualTo(2),
                () -> assertThat(team(overview, "Alpha").getDnfs()).isEqualTo(1),
                () -> assertThat(team(overview, "Alpha").getRacesFinished()).isEqualTo(1),
                () -> assertThat(team(overview, "Empty").getRaces()).isZero(),
                () -> assertThat(team(overview, "Empty").getDnfs()).isZero(),
                () -> assertThat(overview.getDrivers()).extracting(dto -> dto.getDriver().getName())
                        .contains("VaCaNtE12", "Vacante"),
                () -> assertThat(board(service.getRecords().getTeamRecords(), "teamPoints").getRanking())
                        .singleElement().extracting(dto -> dto.getValue().intValue()).isEqualTo(25));
    }

    @Test
    void negativeSeasonUsesTotalAndVacanciesAreIncludedWithoutPoints() {
        Season season = season(1);
        Driver vacant = driver("VaCaNtE12", team("Team", season));
        result(vacant, race(season, 1, 1), null, 0, 0);
        flushAndClear();
        StatisticsOverviewDTO overview = service.getOverview(-1);
        assertThat(overview.getSeason()).isEqualTo(-1);
        assertThat(overview.getDrivers()).singleElement().satisfies(dto -> {
            assertThat(dto.getDriver().getName()).isEqualTo("VaCaNtE12");
            assertThat(dto.getDnfs()).isEqualTo(1);
            assertThat(dto.getPodiumStreak()).isZero();
        });
        assertThat(overview.getTeams().getFirst().getPointsShare()).isZero();
        assertThat(overview.getTeams().getFirst().getDuels()).isEmpty();
        assertThat(overview.getSummary().getDnfRate()).isZero();
        assertThat(overview.getTeams().getFirst().getRaces()).isZero();
        assertThat(overview.getTeams().getFirst().getDnfs()).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void queryCountIsFixedRegardlessOfDriverAndTeamCount(int count) {
        seedTeams(count);
        flushAndClear();
        var statistics = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        StatisticsOverviewDTO overview = service.getOverview(0);
        json.writeValueAsString(overview);
        // Drivers, teams, races, results, sprints, penalties y drivers de equipo.
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(7);
        System.out.println("statistics/overview: " + count + " teams, "
                + statistics.getPrepareStatementCount() + " SELECTs");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void overviewPreservesIndependentDriverTeamRaceAndPenaltySeasons(int scope) {
        Season first = season(1);
        Season second = season(2);
        Team alpha = team("Alpha", first);
        Team beta = team("Beta", second);
        Driver ana = driver("Ana", alpha);
        Driver bea = driver("Bea", beta);
        // The schema permits a season-2 driver in a season-1 team.
        Driver cid = persist(new Driver(null, "Cid", 3, "", second, alpha));
        Race opening = race(first, 1, 1);
        Race foreign = race(second, 2, 1);
        Position runnerUp = position(2, 18);
        result(ana, opening, runnerUp, 0, 0);
        result(ana, foreign, position(1, 25), 1, 1);
        persist(new Sprint(null, foreign, ana, persist(new SprintPosition(null, 1, 8))));
        result(bea, foreign, runnerUp, 0, 0);
        result(cid, foreign, position(3, 15), 0, 0);
        persist(new Penalty(null, foreign, ana, "Other season", persist(new PenaltySeverity(null, "Aviso")), second));
        persist(new Penalty(null, opening, cid, "Other season", persist(new PenaltySeverity(null, "Grave")), first));
        flushAndClear();

        StatisticsOverviewDTO overview = service.getOverview(scope);
        assertThat(overview.getSeason()).isEqualTo(scope);
        // Counters follow driver identity and team membership, even outside the requested calendar.
        assertThat(overview.getDrivers()).extracting(row -> row.getDriver().getName(),
                DriverStatsDTO::getTotalPoints, DriverStatsDTO::getVictories, DriverStatsDTO::getPenalties,
                DriverStatsDTO::getRank, DriverStatsDTO::getPointsBySeason,
                DriverStatsDTO::getRaces, DriverStatsDTO::getRacesFinished)
                .containsExactlyElementsOf(switch (scope) {
                    case 0 -> List.of(tuple("Ana", 52, 1, 1, 1, Map.of(1, 52), 2, 2),
                            tuple("Bea", 18, 0, 0, 2, Map.of(2, 18), 1, 1),
                            tuple("Cid", 15, 0, 1, 3, Map.of(2, 15), 1, 1));
                    case 1 -> List.of(tuple("Ana", 52, 1, 1, 1, Map.of(1, 52), 1, 2));
                    case 2 -> List.of(tuple("Bea", 18, 0, 0, 1, Map.of(2, 18), 1, 1),
                            tuple("Cid", 15, 0, 1, 2, Map.of(2, 15), 1, 1));
                    default -> throw new AssertionError(scope);
                });
        assertThat(overview.getTeams()).extracting(row -> row.getTeam().getName(),
                TeamStatsDTO::getTotalPoints, TeamStatsDTO::getVictories, TeamStatsDTO::getPenalties,
                TeamStatsDTO::getRank, TeamStatsDTO::getPointsBySeason,
                TeamStatsDTO::getRaces, TeamStatsDTO::getRacesFinished)
                .containsExactlyElementsOf(switch (scope) {
                    case 0 -> List.of(tuple("Alpha", 67, 1, 2, 1, Map.of(1, 67), 3, 3),
                            tuple("Beta", 18, 0, 0, 2, Map.of(2, 18), 1, 1));
                    case 1 -> List.of(tuple("Alpha", 67, 1, 2, 1, Map.of(1, 67), 1, 3));
                    case 2 -> List.of(tuple("Beta", 18, 0, 0, 1, Map.of(2, 18), 1, 1));
                    default -> throw new AssertionError(scope);
                });
        // The severity breakdown follows penalty.season, unlike the identity-based penalty count.
        assertThat(overview.getDrivers()).extracting(row -> row.getDriver().getName(), DriverStatsDTO::getPenaltiesBy)
                .containsExactlyElementsOf(switch (scope) {
                    case 0 -> List.of(tuple("Ana", new StatisticsPenaltiesDTO(1, 0, 0)),
                            tuple("Bea", new StatisticsPenaltiesDTO(0, 0, 0)),
                            tuple("Cid", new StatisticsPenaltiesDTO(0, 0, 1)));
                    case 1 -> List.of(tuple("Ana", new StatisticsPenaltiesDTO(0, 0, 0)));
                    case 2 -> List.of(tuple("Bea", new StatisticsPenaltiesDTO(0, 0, 0)),
                            tuple("Cid", new StatisticsPenaltiesDTO(0, 0, 0)));
                    default -> throw new AssertionError(scope);
                });
        List<Long> axis = scope == 0 ? List.of(opening.getId(), foreign.getId())
                : List.of(scope == 1 ? opening.getId() : foreign.getId());
        assertThat(overview.getDriverEvolution().getRaces()).extracting(StatisticsRaceDTO::getId)
                .containsExactlyElementsOf(axis);
        assertThat(overview.getTeamEvolution().getRaces()).extracting(StatisticsRaceDTO::getId)
                .containsExactlyElementsOf(axis);
        assertThat(overview.getDriverEvolution().getSeries()).extracting(row -> row.getDriver().getName(),
                DriverStatisticsSeriesDTO::getCumulative).containsExactlyElementsOf(switch (scope) {
                    case 0 -> List.of(tuple("Ana", List.of(18, 52)), tuple("Bea", List.of(0, 18)),
                            tuple("Cid", List.of(0, 15)));
                    case 1 -> List.of(tuple("Ana", List.of(18)));
                    case 2 -> List.of(tuple("Bea", List.of(18)), tuple("Cid", List.of(15)));
                    default -> throw new AssertionError(scope);
                });
        assertThat(overview.getTeamEvolution().getSeries()).extracting(row -> row.getTeam().getName(),
                TeamStatisticsSeriesDTO::getCumulative).containsExactlyElementsOf(switch (scope) {
                    case 0 -> List.of(tuple("Alpha", List.of(18, 67)), tuple("Beta", List.of(0, 18)));
                    case 1 -> List.of(tuple("Alpha", List.of(18)));
                    case 2 -> List.of(tuple("Beta", List.of(18)));
                    default -> throw new AssertionError(scope);
                });
        assertThat(overview.getSummary()).isEqualTo(switch (scope) {
            case 0 -> new StatisticsSummaryDTO(2, 2, 1, 100.0, 0, 34);
            case 1 -> new StatisticsSummaryDTO(1, 1, 0, null, 0, 0);
            case 2 -> new StatisticsSummaryDTO(1, 1, 1, 0.0, 0, 3);
            default -> throw new AssertionError(scope);
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void existingFieldsAndSeasonPointsMatchLegacyServices(int scope) {
        seedTeams(3);
        Season second = season(2);
        Team team = team("Team 0", second);
        Driver a = driver("Ana 0", team);
        result(a, race(second, 1, 1), position(2, 18), 1, 1);
        flushAndClear();
        StatisticsOverviewDTO overview = service.getOverview(scope);
        assertMatchesFiche(scope, overview);
        assertThat(overview.getDrivers()).allSatisfy(dto ->
                assertThat(dto.getPointsBySeason().values().stream().mapToInt(Integer::intValue).sum())
                        .isEqualTo(dto.getTotalPoints()));
        assertThat(overview.getTeams()).allSatisfy(dto ->
                assertThat(dto.getPointsBySeason().values().stream().mapToInt(Integer::intValue).sum())
                        .isEqualTo(dto.getTotalPoints()));
        if (scope == 0)
            assertThat(driver(overview, "Ana 0").getPointsBySeason()).containsEntry(1, 26).containsEntry(2, 19);
    }

    @Test
    void headToHeadCountsFinishesDnfsTiesAndCommonRacePointsInChronologicalOrder() {
        Season season = season(3);
        Team team = team("Team", season);
        Driver a = driver("Ana", team);
        Driver b = driver("Bea", team);
        Driver duplicate = driver("Ana", team("Other", season));
        Position winner = position(1, 25);
        Position second = position(2, 18);
        SprintPosition sprintWinner = persist(new SprintPosition(null, 1, 8));
        Race later = race(season, 2, 1);
        Race first = race(season, 1, 1);
        Race sameDate = persist(new Race(null, "Same date", "", "", later.getDateStart(), season, 1));
        Race bFinishes = race(season, 3, 1);
        Race bothDnf = race(season, 4, 1);
        Race tied = race(season, 5, 1);
        Race unfinished = race(season, 6, 0);
        Race onlyA = race(season, 7, 1);
        Race onlyB = race(season, 8, 1);
        result(duplicate, first, null, 1, 0);
        result(a, first, winner, 1, 0);
        result(b, first, second, 0, 0);
        result(a, later, second, 0, 0);
        result(b, later, winner, 1, 0);
        result(a, sameDate, second, 0, 0);
        result(b, sameDate, null, 1, 0);
        result(a, bFinishes, null, 1, 0);
        result(b, bFinishes, second, 0, 0);
        result(duplicate, bothDnf, null, 1, 0);
        result(a, bothDnf, null, 0, 0);
        result(b, bothDnf, null, 0, 0);
        result(a, tied, second, 0, 0);
        result(b, tied, second, 0, 0);
        result(a, unfinished, winner, 1, 0);
        result(b, unfinished, second, 0, 0);
        result(a, onlyA, winner, 1, 0);
        result(b, onlyB, winner, 1, 0);
        persist(new Sprint(null, first, a, sprintWinner));
        persist(new Sprint(null, bFinishes, a, sprintWinner));
        persist(new Sprint(null, later, b, sprintWinner));
        persist(new Sprint(null, unfinished, a, sprintWinner));
        persist(new Sprint(null, onlyA, a, sprintWinner));
        Season otherSeason = season(4);
        Team otherTeam = team("Team", otherSeason);
        Race otherRace = race(otherSeason, 1, 1);
        result(driver("Ana", otherTeam), otherRace, winner, 0, 0);
        result(driver("Bea", otherTeam), otherRace, second, 0, 0);
        flushAndClear();

        StatisticsHeadToHeadDTO dto = service.getHeadToHead(3, "Ana", "Bea");
        assertThat(dto.getSeason()).isEqualTo(3);
        assertThat(dto.getA()).isEqualTo("Ana");
        assertThat(dto.getB()).isEqualTo("Bea");
        assertThat(dto.getAheadA()).isEqualTo(2);
        assertThat(dto.getAheadB()).isEqualTo(2);
        assertThat(dto.getComparable()).isEqualTo(4);
        assertThat(dto.getBothDnf()).isEqualTo(1);
        assertThat(dto.getPointsA()).isEqualTo(97);
        assertThat(dto.getPointsB()).isEqualTo(89);
        assertThat(dto.getRaces()).extracting(row -> row.getRace().getId())
                .containsExactly(first.getId(), later.getId(), sameDate.getId(), bFinishes.getId(),
                        bothDnf.getId(), tied.getId());
        assertThat(dto.getRaces()).extracting(StatisticsHeadToHeadRaceDTO::getResult)
                .containsExactly("A", "B", "A", "B", "NONE", "NONE");
        assertThat(dto.getRaces()).extracting(StatisticsHeadToHeadRaceDTO::getPositionA)
                .containsExactly(1, 2, 2, null, null, 2);
        assertThat(dto.getRaces()).extracting(StatisticsHeadToHeadRaceDTO::getPositionB)
                .containsExactly(2, 1, null, 2, null, 2);
        assertThat(dto.getRaces()).allSatisfy(row -> assertThat(row.getRace().getSeason()).isEqualTo(3));
        StatisticsHeadToHeadDTO reverse = service.getHeadToHead(3, "Bea", "Ana");
        assertThat(reverse.getPointsA()).isEqualTo(dto.getPointsB());
        assertThat(reverse.getPointsB()).isEqualTo(dto.getPointsA());
        assertThat(reverse.getRaces()).extracting(StatisticsHeadToHeadRaceDTO::getResult)
                .containsExactly("B", "A", "B", "A", "NONE", "NONE");
    }

    @Test
    void headToHeadMatchesDriverNamesWithTrailingSpacesAndPreservesRequestedNames() {
        Season season = season(5);
        Team team = team("Team", season);
        Driver a = driver("Chamann ", team);
        Driver b = driver("Bea", team);
        Position winner = position(1, 25);
        Position second = position(2, 18);
        Race first = race(season, 1, 1);
        Race secondRace = race(season, 2, 1);
        result(a, first, winner, 0, 0);
        result(b, first, second, 0, 0);
        result(a, secondRace, second, 0, 0);
        result(b, secondRace, winner, 0, 0);
        flushAndClear();

        StatisticsHeadToHeadDTO withoutSpace = service.getHeadToHead(5, "Chamann", "Bea");
        assertThat(withoutSpace.getA()).isEqualTo("Chamann");
        assertThat(withoutSpace.getB()).isEqualTo("Bea");
        assertThat(withoutSpace.getRaces()).extracting(row -> row.getRace().getId())
                .containsExactly(first.getId(), secondRace.getId());
        assertThat(withoutSpace.getAheadA()).isEqualTo(1);
        assertThat(withoutSpace.getAheadB()).isEqualTo(1);

        StatisticsHeadToHeadDTO withSpace = service.getHeadToHead(5, "Chamann ", "Bea");
        assertThat(withSpace.getA()).isEqualTo("Chamann ");
        assertThat(withSpace.getB()).isEqualTo("Bea");
        assertThat(withSpace.getRaces()).extracting(row -> row.getRace().getId())
                .containsExactly(first.getId(), secondRace.getId());
        assertThat(withSpace.getAheadA()).isEqualTo(1);
        assertThat(withSpace.getAheadB()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1, 2, 3, 99})
    void headToHeadReturnsZeroesWithoutCommonFinishedRaces(int scope) {
        seedTeams(1);
        Season separate = season(2);
        Team team = team("Separate", separate);
        Driver a = driver("Ana 0", team);
        Driver b = driver("Bea 0", team);
        Position winner = position(1, 25);
        result(a, race(separate, 1, 1), winner, 1, 0);
        result(b, race(separate, 2, 1), winner, 1, 0);
        Race unfinished = race(separate, 3, 0);
        result(a, unfinished, winner, 1, 0);
        result(b, unfinished, winner, 1, 0);
        Season pending = season(3);
        Team pendingTeam = team("Pending", pending);
        Race pendingRace = race(pending, 1, 0);
        result(driver("Ana 0", pendingTeam), pendingRace, winner, 0, 0);
        result(driver("Bea 0", pendingTeam), pendingRace, winner, 0, 0);
        flushAndClear();

        String bName = scope == 1 ? "Unknown" : "Bea 0";
        assertThat(service.getHeadToHead(scope, "Ana 0", bName))
                .isEqualTo(new StatisticsHeadToHeadDTO(scope, "Ana 0", bName, 0, 0, 0, 0, 0, 0, List.of()));
        assertThat(service.getHeadToHead(scope, "Unknown A", "Unknown B").getRaces()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void headToHeadUsesTwoBatchQueriesRegardlessOfSeasonSize(int count) {
        seedTeams(count);
        flushAndClear();
        var statistics = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();

        StatisticsHeadToHeadDTO dto = service.getHeadToHead(1, " ana 0 ", "BEA 0");
        em.clear();
        json.writeValueAsString(dto);

        assertThat(dto.getAheadA()).isEqualTo(1);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(2);
        System.out.println("statistics/headToHead: " + count + " teams, "
                + statistics.getPrepareStatementCount() + " SELECTs");
    }

    @Test
    void recordsMergePeopleWithinEachSeasonAndExposeAllRecordSections() {
        Season old = season(1);
        Team big = team("Big", old);
        Driver robe = driver("Robe", big);
        Driver transfer = driver("Robe", team("Small", old));
        Driver ana = driver("Ana", big);
        Driver bea = driver("Bea", team("Other", old));
        Driver dubious = driver("Dubious", big);
        Driver vacant = driver("VaCaNtE12", big);
        Driver vacantWithoutNumber = driver("vacante", big);
        Position first = position(1, 25);
        Position second = position(2, 18);
        Race r2 = race(old, 2, 1);
        Race r1 = race(old, 1, 1);
        Race r3 = race(old, 3, 1);
        Race r4 = race(old, 4, 1);
        for (Race race : List.of(r1, r2, r3, r4))
            race.setDateStart(race.getDateStart().minusYears(1));
        result(transfer, r1, null, 1, 1);
        result(robe, r1, first, 1, 1);
        result(robe, r2, second, 0, 1);
        result(robe, r3, null, 0, 0);
        result(ana, r1, second, 0, 0);
        result(ana, r2, first, 0, 1);
        result(ana, r3, first, 0, 1);
        result(ana, r4, null, 0, 0);
        result(bea, r4, first, 0, 0);
        result(vacant, r1, first, 1, 1);
        result(vacantWithoutNumber, r3, null, 0, 0);
        SprintPosition sprintFirst = persist(new SprintPosition(null, 1, 8));
        persist(new Sprint(null, r1, transfer, sprintFirst));
        persist(new Sprint(null, r1, vacant, sprintFirst));
        PenaltySeverity severity = persist(new PenaltySeverity(null, "Leve"));
        persist(new Penalty(null, r1, robe, "Penalty", severity, old));
        for (Race race : List.of(r3, r4)) {
            for (int index = 0; index < 3; index++)
                persist(new Penalty(null, race, dubious, "Penalty", severity, old));
        }
        persist(new Penalty(null, r1, vacant, "Penalty", severity, old));

        Season current = season(2);
        Team next = team("New", current);
        Driver newRobe = driver("Robe", next);
        Driver newAna = driver("Ana", next);
        Race last = race(current, 3, 1);
        Race pending = race(current, 2, 0);
        Race opening = race(current, 1, 1);
        for (Race race : List.of(opening, last)) {
            result(newRobe, race, first, 1, 1);
            result(newAna, race, second, 0, 0);
        }
        // A pending result and sprint must not affect records or accumulated wins.
        result(newAna, pending, first, 1, 1);
        persist(new Sprint(null, pending, newAna, sprintFirst));
        flushAndClear();

        StatisticsRecordsDTO dto = service.getRecords();
        assertThat(dto.getDriverRecords()).extracting(RecordBoardDTO::getKey).containsExactly(
                "poles", "podiums", "fastLaps", "victories", "winRate", "penalties", "racesFinished", "points");
        assertThat(board(dto.getDriverRecords(), "poles").getHolders())
                .extracting(entry -> entry.getDriver().getName() + entry.getSeason())
                .containsExactly("Ana1", "Robe1", "Robe2");
        RecordEntryDTO oldRobe = board(dto.getDriverRecords(), "points").getRanking().stream()
                .filter(entry -> entry.getSeason() == 1 && entry.getDriver().getName().equals("Robe"))
                .findFirst().orElseThrow();
        assertThat(oldRobe.getValue()).isEqualTo(52);
        assertThat(oldRobe.getDriver().getTeam().getName()).isEqualTo("Big");
        assertThat(oldRobe.getDriver().getSeason().getNumber()).isEqualTo(1);
        assertThat(oldRobe.getDriver().getDriverImage()).isEqualTo("");
        assertThat(board(dto.getDriverRecords(), "victories").getValue()).isEqualTo(2);
        assertThat(board(dto.getDriverRecords(), "racesFinished").getValue()).isEqualTo(3);
        RecordBoardDTO rate = board(dto.getDriverRecords(), "winRate");
        assertThat(rate.isPercent()).isTrue();
        assertThat(rate.getValue()).isEqualTo(100d);
        assertThat(rate.getHolders()).singleElement().satisfies(entry -> {
            assertThat(entry.getDriver().getName()).isEqualTo("Robe");
            assertThat(entry.getSeason()).isEqualTo(2);
        });
        assertThat(rate.getRanking()).noneMatch(entry -> entry.getDriver().getName().equals("Bea"));
        assertThat(rate.getRanking()).filteredOn(entry -> entry.getSeason() == 1
                && entry.getDriver().getName().equals("Robe")).singleElement()
                .extracting(RecordEntryDTO::getValue).isEqualTo(33.3d);
        assertThat(board(dto.getDriverRecords(), "penalties").isNegative()).isTrue();
        assertThat(board(dto.getDriverRecords(), "penalties").getValue()).isEqualTo(6);
        assertThat(dto.getDriverRecords()).allSatisfy(record -> assertThat(record.getRanking())
                .noneMatch(entry -> entry.getDriver().getName().toLowerCase().startsWith("vacante")));

        assertThat(dto.getTeamRecords()).extracting(RecordBoardDTO::getKey)
                .containsExactly("teamPoints", "teamVictories", "teamDoublePodiums");
        assertThat(board(dto.getTeamRecords(), "teamPoints").getValue()).isEqualTo(120);
        assertThat(board(dto.getTeamRecords(), "teamVictories").getValue()).isEqualTo(3);
        assertThat(board(dto.getTeamRecords(), "teamDoublePodiums").getValue()).isEqualTo(2);
        assertThat(board(dto.getTeamRecords(), "teamDoublePodiums").getHolders())
                .extracting(entry -> entry.getTeam().getName()).containsExactly("Big", "New");
        assertThat(dto.getTeamRecords()).allSatisfy(record -> assertThat(record.getRanking()).allSatisfy(entry -> {
            assertThat(entry.getDriver()).isNull();
            assertThat(entry.getTeam().getSeason().getNumber()).isEqualTo(entry.getSeason());
        }));

        assertThat(dto.getHolderCounts()).extracting(count -> count.getDriver().getName())
                .containsExactly("Ana", "Robe", "Dubious");
        assertThat(dto.getHolderCounts()).extracting(RecordHolderCountDTO::getCount).containsExactly(5, 4, 1);
        assertThat(dto.getHolderCounts().get(1).getDriver().getId()).isEqualTo(newRobe.getId());
        assertThat(dto.getSeasons()).extracting(RecordSeasonDTO::getNumber).containsExactly(1, 2);
        assertThat(dto.getSeasons()).extracting(RecordSeasonDTO::isInProgress).containsExactly(false, true);
        assertThat(dto.getSeasons().getFirst()).satisfies(season -> {
            assertThat(season.getYear()).isEqualTo(2024);
            assertThat(season.getRaces()).isEqualTo(4);
            assertThat(season.getFinishedRaces()).isEqualTo(4);
            assertThat(season.getLeader().getDriver().getName()).isEqualTo("Ana");
            assertThat(season.getLeader().getDriver().getSeason().getNumber()).isEqualTo(1);
            assertThat(season.getLeader().getPoints()).isEqualTo(68);
            assertThat(season.getLeader().getMargin()).isEqualTo(16);
        });
        assertThat(dto.getSeasons().getLast().getLeader().getPoints()).isEqualTo(52);
        assertThat(dto.getSeasons().getLast().getLeader().getMargin()).isEqualTo(16);
        assertThat(dto.getSeasons().getLast().getRaces()).isEqualTo(3);
        assertThat(dto.getSeasons().getLast().getFinishedRaces()).isEqualTo(2);
        assertThat(dto.getVictoryProgress().getRaces()).extracting(race -> race.getRace().getId())
                .containsExactly(r1.getId(), r2.getId(), r3.getId(), r4.getId(), opening.getId(), pending.getId(), last.getId());
        assertThat(dto.getVictoryProgress().getRaces()).extracting(VictoryRaceDTO::isPlayed)
                .containsExactly(true, true, true, true, true, false, true);
        assertThat(dto.getVictoryProgress().getRaces()).extracting(VictoryRaceDTO::getOrder)
                .containsExactly(1, 2, 3, 4, 1, 2, 3);
        assertThat(dto.getVictoryProgress().getSeries().getFirst()).satisfies(series -> {
            assertThat(series.getDriver().getId()).isEqualTo(newRobe.getId());
            assertThat(series.getWins()).containsExactly(1, 1, 1, 1, 2, null, 3);
        });
    }

    @Test
    void recordsUseCompetitionRanksAndIncludeEveryTieAtTheFifthValue() {
        Season season = season(1);
        Team team = team("Team", season);
        List<Race> calendar = java.util.stream.IntStream.rangeClosed(1, 5)
                .mapToObj(day -> race(season, day, 1)).toList();
        int[] poles = {5, 5, 4, 3, 2, 2, 1};
        for (int index = poles.length - 1; index >= 0; index--) {
            Driver driver = driver("Driver " + index, team);
            for (int day = 0; day < poles[index]; day++)
                result(driver, calendar.get(day), null, 0, 1);
        }
        flushAndClear();
        StatisticsRecordsDTO dto = service.getRecords();
        RecordBoardDTO board = board(dto.getDriverRecords(), "poles");
        assertThat(board.getHolders()).hasSize(2);
        assertThat(board.getRanking()).extracting(RecordEntryDTO::getRank).containsExactly(1, 1, 3, 4, 5, 5);
        assertThat(board.getRanking()).extracting(entry -> entry.getDriver().getName())
                .containsExactly("Driver 0", "Driver 1", "Driver 2", "Driver 3", "Driver 4", "Driver 5");
        assertThat(board.getRanking()).containsAll(board.getHolders());
        assertThat(dto.getDriverRecords()).extracting(RecordBoardDTO::getKey).containsExactly("poles");
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 5})
    void winRateRequiresAtLeastHalfTheFinishedCalendarIncludingRetirements(int finishedCount) {
        Season season = season(1);
        Team team = team("Team", season);
        Driver eligible = driver("Eligible", team);
        Driver shortSample = driver("Short", team);
        Position winner = position(1, 25);
        int half = (finishedCount + 1) / 2;
        for (int index = 0; index < finishedCount; index++) {
            Race race = race(season, index + 1, 1);
            if (index < half)
                result(eligible, race, index == 0 ? winner : null, 0, 0);
            if (index < half - 1)
                result(shortSample, race, winner, 0, 0);
        }
        race(season, finishedCount + 1, 0);
        flushAndClear();
        RecordBoardDTO rate = board(service.getRecords().getDriverRecords(), "winRate");
        assertThat(rate.getValue()).isEqualTo(finishedCount == 4 ? 50d : 33.3d);
        assertThat(rate.getRanking()).singleElement()
                .extracting(entry -> entry.getDriver().getName()).isEqualTo("Eligible");
    }

    @Test
    void recordsKeepAllHoldersEvenWhenMoreThanFiveShareFirstPlace() {
        seedTeams(7);
        flushAndClear();
        StatisticsRecordsDTO records = service.getRecords();
        RecordBoardDTO victories = board(records.getDriverRecords(), "victories");
        assertThat(victories.getHolders()).hasSize(7);
        assertThat(records.getHolderCounts()).extracting(count -> count.getDriver().getName())
                .containsExactly("Ana 0", "Ana 1", "Ana 2", "Ana 3", "Ana 4", "Ana 5", "Ana 6");
        assertThat(records.getHolderCounts()).extracting(RecordHolderCountDTO::getCount)
                .containsExactly(7, 7, 7, 7, 7, 7, 7);
        assertThat(victories.getRanking()).hasSize(7).allSatisfy(entry -> assertThat(entry.getRank()).isEqualTo(1));
    }

    @Test
    void victoryProgressSelectsFivePeopleByWinsThenPointsThenNameAndUsesDateAndIdOrder() {
        Season season = season(1);
        Team team = team("Team", season);
        Race first = race(season, 1, 1);
        Race second = persist(new Race(null, "Second race", "", "", first.getDateStart(), season, 1));
        Race pending = race(season, 2, 0);
        Position winner = position(1, 25);
        String[] names = {"Zed", "Bea", "Ana", "Cid", "Eli", "Dan", "Fox"};
        int[] extra = {25, 20, 20, 18, 0, 0, 100};
        for (int index = 0; index < names.length; index++) {
            Driver driver = driver(names[index], team);
            if (index < 6)
                result(driver, first, winner, 0, 0);
            result(driver, second, position(index == 0 ? 1 : 2, extra[index]), 0, 0);
        }
        flushAndClear();
        VictoryProgressDTO progress = service.getRecords().getVictoryProgress();
        assertThat(progress.getSeries()).extracting(series -> series.getDriver().getName())
                .containsExactly("Zed", "Ana", "Bea", "Cid", "Dan");
        assertThat(progress.getRaces()).extracting(race -> race.getRace().getId())
                .containsExactly(first.getId(), second.getId(), pending.getId());
        assertThat(progress.getSeries().getFirst().getWins()).containsExactly(1, 2, null);
        assertThat(progress.getSeries().subList(1, 5)).allSatisfy(series ->
                assertThat(series.getWins()).containsExactly(1, 1, null));
    }

    @Test
    void recordsHandleEmptyDatabaseAndPendingSeasonsAndSingleDriverLeader() {
        StatisticsRecordsDTO empty = service.getRecords();
        assertThat(empty.getSeasons()).isEmpty();
        assertThat(empty.getDriverRecords()).isEmpty();
        assertThat(empty.getTeamRecords()).isEmpty();
        assertThat(empty.getHolderCounts()).isEmpty();
        assertThat(empty.getVictoryProgress().getRaces()).isEmpty();
        assertThat(empty.getVictoryProgress().getSeries()).isEmpty();

        Season old = season(1);
        Driver solo = driver("Solo", team("Team", old));
        Race played = race(old, 1, 1);
        race(old, 2, 0);
        result(solo, played, position(1, 25), 0, 0);
        Season latest = season(2);
        driver("Waiting", team("Next", latest));
        race(latest, 3, 0);
        season(3); // Seasons with no calendar do not appear.
        flushAndClear();
        StatisticsRecordsDTO dto = service.getRecords();
        assertThat(dto.getSeasons()).hasSize(2);
        assertThat(dto.getSeasons().getFirst().getLeader().getMargin()).isZero();
        assertThat(dto.getSeasons().getLast().getLeader()).isNull();
        assertThat(dto.getSeasons().getLast().isInProgress()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10})
    void recordsUseFiveBatchQueriesIncludingDetachedSerialization(int count) {
        seedTeams(count);
        flushAndClear();
        var statistics = em.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        statistics.clear();
        StatisticsRecordsDTO dto = service.getRecords();
        em.clear();
        json.writeValueAsString(dto);
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(5);
        System.out.println("statistics/records: " + count + " teams, "
                + statistics.getPrepareStatementCount() + " SELECTs");
    }

    private RecordBoardDTO board(List<RecordBoardDTO> boards, String key) {
        return boards.stream().filter(board -> board.getKey().equals(key)).findFirst().orElseThrow();
    }

    /** Cada nombre del overview publica las mismas cifras que su ficha. */
    private void assertMatchesFiche(int season, StatisticsOverviewDTO overview) {
        List<String> fields = List.of("poles", "fastlaps", "racesFinished", "totalPoints", "penalties",
                "victories", "podiums", "averagePosition");
        var driversByName = (season == 0 ? drivers.findAll() : drivers.findAllBySeason(season)).stream()
                .collect(java.util.stream.Collectors.groupingBy(Driver::getName));
        assertThat(overview.getDrivers()).hasSize(driversByName.size());
        driversByName.forEach((name, records) -> {
            JsonNode actual = json.valueToTree(driver(overview, name));
            JsonNode fiche = json.valueToTree(driverService.getAllInfoDriver(records));
            for (String field : fields)
                assertThat(actual.get(field)).as(name + "." + field).isEqualTo(fiche.get(field));
            assertThat(actual.get("driver")).isEqualTo(fiche.get("driver"));
        });
        var teamsByName = (season == 0 ? teams.findAll() : teams.findBySeason(season)).stream()
                .sorted(java.util.Comparator.comparing(Team::getId))
                .collect(java.util.stream.Collectors.groupingBy(Team::getName));
        assertThat(overview.getTeams()).hasSize(teamsByName.size());
        teamsByName.forEach((name, records) -> {
            JsonNode actual = json.valueToTree(team(overview, name));
            JsonNode fiche = json.valueToTree(teamService.getAllInfoTeam(records));
            for (String field : fields)
                assertThat(actual.get(field)).as(name + "." + field).isEqualTo(fiche.get(field));
            assertThat(actual.get("team")).isEqualTo(fiche.get("team"));
        });
    }

    private void loadReference(JsonNode fixture) {
        Map<String, Position> positions = new HashMap<>();
        Map<String, SprintPosition> sprintPositions = new HashMap<>();
        Map<String, PenaltySeverity> severities = new HashMap<>();
        for (JsonNode seasonNode : fixture.get("seasons")) {
            Season season = persist(new Season(null, "Season " + seasonNode.get("number").asInt(),
                    seasonNode.get("number").asInt(), seasonNode.get("year").asInt()));
            Map<String, Team> seasonTeams = new HashMap<>();
            Map<String, Driver> seasonDrivers = new HashMap<>();
            for (JsonNode raceNode : seasonNode.get("races")) {
                Race race = persist(new Race(null, raceNode.get("name").asText(), "", "",
                        LocalDateTime.parse(raceNode.get("date").asText()), season, raceNode.get("finished").asInt()));
                for (JsonNode row : raceNode.get("results")) {
                    Driver driver = referenceDriver(row, season, seasonTeams, seasonDrivers);
                    Position position = row.get(2).isNull() ? null : positions.computeIfAbsent(
                            row.get(2).asInt() + ":" + row.get(3).asInt(),
                            key -> position(row.get(2).asInt(), row.get(3).asInt()));
                    result(driver, race, position, row.get(4).asInt(), row.get(5).asInt());
                }
                for (JsonNode row : raceNode.get("sprints")) {
                    Driver driver = referenceDriver(row, season, seasonTeams, seasonDrivers);
                    SprintPosition position = row.get(2).isNull() ? null : sprintPositions.computeIfAbsent(
                            row.get(2).asInt() + ":" + row.get(3).asInt(),
                            key -> persist(new SprintPosition(null, row.get(2).asInt(), row.get(3).asInt())));
                    persist(new Sprint(null, race, driver, position));
                }
                for (JsonNode row : raceNode.get("penalties")) {
                    Driver driver = seasonDrivers.values().stream().filter(d -> d.getName().equals(row.get(0).asText()))
                            .findFirst().orElseThrow();
                    PenaltySeverity severity = severities.computeIfAbsent(row.get(1).asText(),
                            name -> persist(new PenaltySeverity(null, name)));
                    persist(new Penalty(null, race, driver, "Penalty", severity, season));
                }
            }
        }
    }

    private Driver referenceDriver(JsonNode row, Season season, Map<String, Team> seasonTeams,
            Map<String, Driver> seasonDrivers) {
        Team team = seasonTeams.computeIfAbsent(row.get(1).asText(), name -> team(name, season));
        return seasonDrivers.computeIfAbsent(row.get(0).asText() + ":" + team.getName(),
                key -> driver(row.get(0).asText(), team));
    }

    private void seedTeams(int count) {
        Season season = season(1);
        Race race = race(season, 1, 1);
        Position position = position(1, 25);
        for (int index = 0; index < count; index++) {
            Team team = team("Team " + index, season);
            result(driver("Ana " + index, team), race, position, 1, 1);
            result(driver("Bea " + index, team), race, null, 0, 0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"drivers", "specific drivers", "all-season drivers", "all-season specific drivers",
            "teams", "overview drivers", "overview teams", "driver evolution", "team evolution"})
    void everyChampionshipOrderingUsesRaceCountbackAcrossAllRotations(String output) {
        Season season = season(7);
        List<Driver> roster = java.util.stream.Stream.of("Alpha", "beta", "Gamma", "zulu")
                .map(name -> driver(name, team(name, season))).toList();
        Race first = race(season, 1, 1);
        Race last = race(season, 2, 1);
        List<Position> positions = List.of(position(1, 25), position(2, 18), position(3, 15),
                position(4, 12), position(5, 10));
        List<Result> openingRows = roster.stream().map(d -> result(d, first, positions.get(0), 0, 0)).toList();
        List<Result> lastRows = roster.stream().map(d -> result(d, last, positions.get(2), 0, 0)).toList();
        // All totals are 50. Race signatures: (1 win,0 seconds), (0,1), (0,1), (0,0).
        // The weakest race driver wins the sprint; sprint podiums must never affect countback.
        int[] opening = {0, 1, 3, 2};
        int[] closing = {2, 3, 1, 4};
        int[] sprintPoints = {10, 20, 20, 25};
        List<SprintPosition> sprintPositions = new java.util.ArrayList<>();
        for (int role = 0; role < 4; role++) sprintPositions.add(persist(new SprintPosition(null, 4 - role, sprintPoints[role])));
        List<Sprint> sprintRows = roster.stream().map(d -> persist(new Sprint(null, last, d, sprintPositions.get(0)))).toList();
        List<org.junit.jupiter.api.function.Executable> checks = new java.util.ArrayList<>();
        for (int rotation = 0; rotation < 4; rotation++) {
            final int turn = rotation;
            for (int index = 0; index < 4; index++) {
                int role = (index + rotation) % 4;
                openingRows.get(index).setPosition(positions.get(opening[role]));
                lastRows.get(index).setPosition(positions.get(closing[role]));
                sprintRows.get(index).setPosition(sprintPositions.get(role));
            }
            em.flush();
            List<String> expected = java.util.stream.IntStream.range(0, 4).boxed()
                    .sorted(java.util.Comparator.<Integer>comparingInt(index -> {
                        int role = (index + turn) % 4;
                        return role == 2 ? 1 : role;
                    }).thenComparing(index -> roster.get(index).getName(), String.CASE_INSENSITIVE_ORDER)
                            .thenComparing(index -> roster.get(index).getId()))
                    .map(index -> roster.get(index).getName()).toList();
            List<String> actual = championshipNames(output, season.getNumber(), roster);
            // Same identities and HashMap keys in all rotations. Points-only iteration cannot satisfy them all.
            checks.add(() -> assertThat(actual).as(output + ", role rotation " + turn).containsExactlyElementsOf(expected));
        }
        org.junit.jupiter.api.Assertions.assertAll(checks);
    }

    private List<String> championshipNames(String output, int season, List<Driver> roster) {
        return switch (output) {
            case "drivers", "all-season drivers" -> resultService.getTotalResultsPerDriver(
                    output.startsWith("all-season") ? 0 : season).stream().map(row -> row.getDriver().getName()).toList();
            case "specific drivers", "all-season specific drivers" -> resultService.getTotalResultsSpecificPerDriver(
                    output.startsWith("all-season") ? 0 : season, roster.stream().map(Driver::getId).toList())
                    .stream().map(row -> row.getDriver().getName()).toList();
            case "teams" -> teamService.getTeamWithDriversDTO(roster).stream().map(row -> row.getTeam().getName()).toList();
            case "overview drivers" -> service.getOverview(season).getDrivers().stream().map(row -> row.getDriver().getName()).toList();
            case "overview teams" -> service.getOverview(season).getTeams().stream().map(row -> row.getTeam().getName()).toList();
            case "driver evolution" -> service.getOverview(season).getDriverEvolution().getSeries().stream().map(row -> row.getDriver().getName()).toList();
            case "team evolution" -> service.getOverview(season).getTeamEvolution().getSeries().stream().map(row -> row.getTeam().getName()).toList();
            default -> throw new AssertionError(output);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = {"drivers", "specific drivers", "all-season drivers", "all-season specific drivers", "teams",
            "overview drivers", "overview teams"})
    void standingsJsonExposesCompetitionRanksForFullCountbackTies(String output) {
        Season season = season(7);
        Race first = race(season, 1, 1);
        Race last = race(season, 2, 1);
        List<Driver> roster = java.util.stream.Stream.of("Leader", "SecondA", "SecondB", "Fourth")
                .map(name -> driver(name, team(name, season))).toList();
        Position win = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        Position fourth = position(4, 12);
        Position fifth = position(5, 10);
        Position[] opening = {win, second, fourth, third};
        Position[] closing = {third, fourth, second, fifth};
        int[] bonus = {10, 20, 20, 25};
        for (int index = 0; index < 4; index++) {
            Driver driver = roster.get(index);
            result(driver, first, opening[index], 0, 0);
            result(driver, last, closing[index], 0, 0);
            persist(new Sprint(null, last, driver, persist(new SprintPosition(null, 4 - index, bonus[index]))));
        }
        em.flush();
        Object standings = switch (output) {
            case "drivers", "all-season drivers" -> resultService.getTotalResultsPerDriver(output.startsWith("all-season") ? 0 : 7);
            case "specific drivers", "all-season specific drivers" -> resultService.getTotalResultsSpecificPerDriver(output.startsWith("all-season") ? 0 : 7, roster.stream().map(Driver::getId).toList());
            case "teams" -> teamService.getTeamWithDriversDTO(roster);
            case "overview drivers" -> service.getOverview(7).getDrivers();
            case "overview teams" -> service.getOverview(7).getTeams();
            default -> throw new AssertionError(output);
        };
        JsonNode wire = json.readTree(json.writeValueAsString(standings));
        String identity = output.endsWith("teams") ? "team" : "driver";
        Map<String, Integer> expected = Map.of("Leader", 1, "SecondA", 2, "SecondB", 2, "Fourth", 4);
        org.junit.jupiter.api.Assertions.assertAll(java.util.stream.StreamSupport.stream(wire.spliterator(), false)
                .map(row -> () -> assertThat(row.path("rank").asInt()).as(row.path(identity).path("name").asText())
                        .isEqualTo(expected.get(row.path(identity).path("name").asText()))));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"drivers,wins", "specific drivers,wins", "overview drivers,wins", "driver evolution,wins",
            "drivers,seconds", "specific drivers,seconds", "overview drivers,seconds", "driver evolution,seconds"})
    void allSeasonsMergesByNameBeforeOrderingAndAccumulatesRaceWinsAndSeconds(String output, String criterion) {
        Season old = season(6);
        Season current = season(7);
        Driver oldZulu = driver("Zulu", team("Old", old));
        Driver newZulu = driver("Zulu", team("New", current));
        Driver alpha = driver("Alpha", team("Alpha", current));
        Race earlier = race(old, 1, 1);
        Race middle = race(current, 2, 1);
        Race latest = race(current, 3, 1);
        Position win = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        boolean wins = criterion.equals("wins");
        result(oldZulu, earlier, wins ? win : second, 0, 0);
        result(newZulu, middle, wins ? win : second, 0, 0);
        result(alpha, middle, wins ? second : third, 0, 0);
        result(alpha, latest, wins ? win : second, 0, 0);
        persist(new Sprint(null, latest, alpha, persist(new SprintPosition(null, 1, wins ? 7 : 3))));
        em.flush();
        List<String> actual = championshipNames(output.equals("drivers") ? "all-season drivers"
                : output.equals("specific drivers") ? "all-season specific drivers" : output,
                0, List.of(oldZulu, newZulu, alpha));
        assertThat(actual).containsExactly("Zulu", "Alpha");
    }

    @ParameterizedTest
    @ValueSource(strings = {"drivers", "specific drivers", "teams", "overview drivers", "overview teams", "driver evolution", "team evolution"})
    void equalCountbackUsesCaseInsensitiveNamesThenIdRatherThanCaseOrHashIteration(String output) {
        Season season = season(7);
        Race race = race(season, 1, 1);
        Position position = position(3, 15);
        List<Driver> roster = java.util.stream.Stream.of("alpha", "ALPHA", "Beta", "zulu")
                .map(name -> driver(name, team(name, season))).toList();
        roster.forEach(driver -> result(driver, race, position, 0, 0));
        em.flush();
        assertThat(championshipNames(output, 7, roster)).containsExactly("alpha", "ALPHA", "Beta", "zulu");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"drivers,wins", "teams,wins", "drivers,seconds", "teams,seconds"})
    void previousCountbackExcludesTheLastRaceWhenComputingPositionChangeArrows(String output, String criterion) {
        Season season = season(7);
        Driver alpha = driver("Alpha", team("Alpha", season));
        Driver zulu = driver("Zulu", team("Zulu", season));
        Race first = race(season, 1, 1);
        Race last = race(season, 2, 1);
        Position win = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        // Before the last race points tie, but Zulu has the better race countback.
        result(zulu, first, criterion.equals("wins") ? win : second, 0, 0);
        result(alpha, first, criterion.equals("wins") ? second : third, 0, 0);
        persist(new Sprint(null, first, alpha, persist(new SprintPosition(null, 1, criterion.equals("wins") ? 7 : 3))));
        // Afterwards Alpha has 50 and Zulu 43. Counting the last win in the previous
        // standings incorrectly puts Alpha first by name and produces SAME arrows.
        result(alpha, last, win, 0, 0);
        result(zulu, last, second, 0, 0);
        em.flush();
        Object standings = output.equals("drivers") ? resultService.getTotalResultsPerDriver(7)
                : teamService.getTeamWithDriversDTO(List.of(alpha, zulu));
        JsonNode wire = json.readTree(json.writeValueAsString(standings));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(wire.get(0).path("positionChange").asText()).isEqualTo("ADVANCED"),
                () -> assertThat(wire.get(0).path("positionChangeAmount").asInt()).isEqualTo(1),
                () -> assertThat(wire.get(1).path("positionChange").asText()).isEqualTo("DROPPED"),
                () -> assertThat(wire.get(1).path("positionChangeAmount").asInt()).isEqualTo(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"drivers", "specific drivers", "teams", "overview drivers", "overview teams", "driver evolution", "team evolution"})
    void countbackCountsAllWinsAndSecondsRatherThanMerelyTheirPresence(String output) {
        Season season = season(7);
        List<Driver> roster = java.util.stream.Stream.of("Alpha", "Zulu").map(name -> driver(name, team(name, season))).toList();
        List<Race> calendar = List.of(race(season, 1, 1), race(season, 2, 1), race(season, 3, 1));
        Position win = position(1, 25);
        Position second = position(2, 18);
        Position third = position(3, 15);
        List<List<Result>> rows = roster.stream().map(d -> calendar.stream().map(r -> result(d, r, third, 0, 0)).toList()).toList();
        List<Sprint> sprintRows = roster.stream().map(d -> persist(new Sprint(null, calendar.getLast(), d, null))).toList();
        List<org.junit.jupiter.api.function.Executable> checks = new java.util.ArrayList<>();
        for (boolean wins : List.of(true, false)) {
            Position[] stronger = wins ? new Position[] {win, win, third} : new Position[] {second, second, third};
            Position[] weaker = wins ? new Position[] {second, second, win} : new Position[] {third, third, second};
            SprintPosition bonus = persist(new SprintPosition(null, 1, wins ? 4 : 3));
            for (int superior = 0; superior < 2; superior++) {
                for (int index = 0; index < 2; index++) {
                    for (int round = 0; round < 3; round++) rows.get(index).get(round).setPosition((index == superior ? stronger : weaker)[round]);
                    sprintRows.get(index).setPosition(index == superior ? null : bonus);
                }
                em.flush();
                List<String> actual = championshipNames(output, 7, roster);
                List<String> expected = List.of(roster.get(superior).getName(), roster.get(1 - superior).getName());
                checks.add(() -> assertThat(actual).as(output + (wins ? " wins" : " seconds")).containsExactlyElementsOf(expected));
            }
        }
        org.junit.jupiter.api.Assertions.assertAll(checks);
    }

    @ParameterizedTest
    @ValueSource(strings = {"drivers", "teams"})
    void arrowsCompareCompetitionRanksWhenThePreviousStandingsHadAGenuineTie(String output) {
        Season season = season(7);
        Driver alpha = driver("Alpha", team("Alpha", season));
        Driver beta = driver("Beta", team("Beta", season));
        Race first = race(season, 1, 1);
        Race last = race(season, 2, 1);
        result(alpha, first, position(3, 15), 0, 0);
        result(beta, first, position(4, 12), 0, 0);
        persist(new Sprint(null, first, beta, persist(new SprintPosition(null, 1, 3))));
        // Before: both rank 1 (15 points, no wins or seconds). After: Alpha 1, Beta 2.
        result(alpha, last, null, 1, 0);
        result(beta, last, null, 0, 0);
        em.flush();
        Object standings = output.equals("drivers") ? resultService.getTotalResultsPerDriver(7)
                : teamService.getTeamWithDriversDTO(List.of(alpha, beta));
        JsonNode wire = json.readTree(json.writeValueAsString(standings));
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(wire.get(0).path("positionChange").asText()).isEqualTo("SAME"),
                () -> assertThat(wire.get(0).path("positionChangeAmount").asInt()).isZero(),
                () -> assertThat(wire.get(1).path("positionChange").asText()).isEqualTo("DROPPED"),
                () -> assertThat(wire.get(1).path("positionChangeAmount").asInt()).isEqualTo(1));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void onlyAbandonmentsPublishNullPositionsInProfilesAndStatistics(int scope) throws Exception {
        Team first = team("Team", season(2));
        Team latest = team("Team", season(3));
        Driver older = driver("Ana", first);
        Driver current = driver("Ana", latest);
        result(older, race(first.getSeason(), 1, 1), null, 0, 0);
        result(current, race(latest.getSeason(), 2, 1), null, 0, 0);
        flushAndClear();
        List<Driver> roster = drivers.findForStatistics(scope);
        List<Team> selectedTeams = teams.findForStatistics(scope);
        var profile = driverService.getAllInfoDriver(roster);
        var teamProfile = teamService.getAllInfoTeam(selectedTeams);
        for (Object info : List.of(profile, teamProfile)) {
            JsonNode wire = json.readTree(json.writeValueAsString(info));
            assertThat(wire.has("bestPosition")).isTrue();
            assertThat(wire.path("bestPosition").isNull()).isTrue();
            assertThat(wire.has("averagePosition")).isTrue();
            assertThat(wire.path("averagePosition").isNull()).isTrue();
        }
        var overview = service.getOverview(scope);
        for (Object stats : List.of(overview.getDrivers().getFirst(), overview.getTeams().getFirst())) {
            JsonNode wire = json.readTree(json.writeValueAsString(stats));
            assertThat(wire.has("averagePosition")).isTrue();
            assertThat(wire.path("averagePosition").isNull()).isTrue();
        }
        assertThat(service.getRecords()).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 3})
    void overviewExcludesDriversWithoutSeasonFromBreakdownsAndEvolution(int scope) {
        Season season = season(3);
        Team regularTeam = team("Regular", season);
        Team orphanTeam = team("Orphan", season);
        Driver regular = driver("Ana", regularTeam);
        Driver orphan = persist(new Driver(null, "Ana", 2, "", null, orphanTeam));
        Race closed = race(season, 1, 1);
        result(orphan, closed, position(1, 25), 0, 0);
        result(regular, closed, position(2, 18), 0, 0);
        persist(new Sprint(null, closed, orphan, persist(new SprintPosition(null, 1, 8))));
        persist(new Penalty(null, closed, orphan, "Penalty", persist(new PenaltySeverity(null, "Leve")), season));
        flushAndClear();

        var overview = service.getOverview(scope);
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertThat(overview.getSummary().getDistinctWinners()).isZero(),
                () -> assertThat(driver(overview, "Ana").getPositionDistribution()[0]).isZero(),
                () -> assertThat(driver(overview, "Ana").getPositionDistribution()[1]).isEqualTo(1),
                () -> assertThat(driver(overview, "Ana").getPenaltiesBy().getMinor()).isZero(),
                () -> assertThat(team(overview, "Orphan").getRaces()).isZero(),
                () -> assertThat(team(overview, "Orphan").getDrivers()).isEmpty(),
                () -> assertThat(team(overview, "Orphan").getTotalPoints()).isEqualTo(33),
                () -> assertThat(team(overview, "Orphan").getPenalties()).isEqualTo(1),
                () -> assertThat(overview.getDriverEvolution().getSeries()).singleElement()
                        .extracting(DriverStatisticsSeriesDTO::getCumulative).isEqualTo(List.of(18)),
                () -> assertThat(overview.getTeamEvolution().getSeries())
                        .extracting(series -> series.getTeam().getName()).containsExactly("Regular"));
    }

    private DriverStatsDTO driver(StatisticsOverviewDTO overview, String name) {
        return overview.getDrivers().stream().filter(dto -> dto.getDriver().getName().equals(name)).findFirst().orElseThrow();
    }

    private TeamStatsDTO team(StatisticsOverviewDTO overview, String name) {
        return overview.getTeams().stream().filter(dto -> dto.getTeam().getName().equals(name)).findFirst().orElseThrow();
    }

    private Season season(int number) {
        return persist(new Season(null, "Season " + number, number, 2023 + number));
    }

    private Team team(String name, Season season) {
        return persist(new Team(null, name, "", "", season));
    }

    private Driver driver(String name, Team team) {
        return persist(new Driver(null, name, 1, "", team.getSeason(), team));
    }

    private Race race(Season season, int day, int finished) {
        return persist(new Race(null, "Race " + day, "", "", LocalDateTime.of(2026, 1, day, 12, 0), season, finished));
    }

    private Position position(int number, int points) {
        return persist(new Position(null, number, points));
    }

    private Result result(Driver driver, Race race, Position position, int fastlap, int pole) {
        return persist(new Result(null, race, driver, position, fastlap, pole));
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }
}
