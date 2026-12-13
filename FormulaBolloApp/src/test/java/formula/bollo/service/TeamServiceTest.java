package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import formula.bollo.entity.*;
import formula.bollo.enums.PositionChange;
import formula.bollo.model.*;
import formula.bollo.repository.*;
import formula.bollo.mapper.*;

@ExtendWith(MockitoExtension.class)
class TeamServiceTest {

    @Test
    void agrupaEquiposConElMismoIdAunqueCambieElLogo() {
        Season season = new Season(1L, "Temporada", 1, 2026);
        Team first = new Team(1L, "Equipo", "", "anterior.png", season);
        Team second = new Team(1L, "Equipo", "", "nuevo.png", season);
        Driver ana = new Driver(1L, "Ana", 1, "", season, first);
        Driver bea = new Driver(2L, "Bea", 2, "", season, second);
        when(teamMapper.teamToTeamDTO(any())).thenAnswer(call ->
                Mappers.getMapper(TeamMapper.class).teamToTeamDTO(call.getArgument(0)));
        when(driverMapper.driverToDriverDTO(any())).thenAnswer(call ->
                Mappers.getMapper(DriverMapper.class).driverToDriverDTO(call.getArgument(0)));

        List<TeamWithDriversDTO> teams = teamService.getTeamWithDriversDTO(List.of(ana, bea));

        assertEquals(1, teams.size());
        assertEquals(2, teams.getFirst().getDrivers().size());
    }

    @Test
    void latestRaceUsesDateAndStableIdWithUnorderedResults() {
        Season season = new Season(1L, "Season", 1, 2026);
        Team team = new Team(1L, "Team", "", "", season);
        Driver driver = new Driver(1L, "Driver", 1, "", season, team);
        LocalDateTime date = LocalDateTime.of(2026, 2, 1, 0, 0);
        Race latest = new Race(3L, "Latest", "", "", date, season, 1);
        Race tied = new Race(2L, "Tied", "", "", date, season, 1);
        Race older = new Race(99L, "Older", "", "", date.minusDays(1), season, 1);
        when(resultRepository.findByDriverIds(List.of(1L))).thenReturn(List.of(
                new Result(1L, latest, driver, null, 0, 0), new Result(2L, tied, driver, null, 0, 0),
                new Result(3L, older, driver, null, 0, 0)));
        when(teamMapper.teamToTeamDTO(team)).thenReturn(new TeamDTO(1L, "Team", "", "", null));

        teamService.getTeamWithDriversDTO(List.of(driver));

        org.mockito.Mockito.verify(resultRepository).findByRaceId(3);
        org.mockito.Mockito.verify(sprintRepository).findPublishedByRaceId(3);
    }

    @InjectMocks
    private TeamService teamService;

    @Mock
    private ResultRepository resultRepository;
    @Mock
    private SprintRepository sprintRepository;
    @Mock
    private DriverRepository driverRepository;
    @Mock
    private ConstructorRepository constructorRepository;
    @Mock
    private TeamMapper teamMapper;
    @Mock
    private DriverMapper driverMapper;
    @Mock
    private ResultMapper resultMapper;
    @Mock
    private DriverService driverService;

    @Test
    void totalsByNameOfNoTeamsDoesNotReadRepositories() {
        assertEquals(List.of(), teamService.totalsByName(List.of(),
                DriverService.Rows.from(List.of(), List.of(), List.of())).byName());
        verifyNoInteractions(resultRepository, sprintRepository, driverRepository, constructorRepository,
                driverService);
    }

    @Test
    void teamProfileLoadsDriversForEverySeasonInOneQuery() {
        BatchFixture fixture = new BatchFixture();
        List<Team> teams = fixture.teams.subList(0, 5);
        List<Long> ids = teams.stream().map(Team::getId).toList();

        TeamInfoDTO info = fixture.service.getAllInfoTeam(teams);

        assertNotNull(info);
        assertEquals(teams.getLast().getId(), info.getTeam().getId());
        assertTrue(info.getTotalPoints() > 0);
        verify(fixture.driversRepository).findByTeamIdIn(ids);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3 })
    void totalsByNameMatchTheProfileIncludingEmptyTeamsAndRetirements(int season) {
        BatchFixture fixture = new BatchFixture();
        List<Team> teams = new ArrayList<>(fixture.teams.stream()
                .filter(team -> season == 0 || team.getSeason().getNumber() == season).toList());
        // A deliberately different order from the bulk repository response.
        Collections.reverse(teams);
        Map<String, List<Team>> byName = new LinkedHashMap<>();
        teams.forEach(team -> byName.computeIfAbsent(team.getName(), name -> new ArrayList<>()).add(team));
        List<TeamInfoDTO> expected = byName.values().stream().map(records -> {
            TeamInfoDTO profile = fixture.service.getAllInfoTeam(records);
            // Lo que el overview no publica.
            profile.setConstructors(0);
            profile.setBestPosition(null);
            profile.setLast5Results(null);
            return profile;
        }).toList();

        TeamService.Totals totals = fixture.service.totalsByName(teams, fixture.rows());

        assertEquals(expected, totals.byName());
        for (Team team : teams)
            assertEquals(fixture.service.getAllInfoTeam(List.of(team)).getTotalPoints(),
                    totals.pointsByTeamId().getOrDefault(team.getId(), 0));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 5 })
    void totalsByNameRepositoryCallsAreConstant(int teamCount) {
        BatchFixture fixture = new BatchFixture();
        List<Team> teams = fixture.teams.subList(0, teamCount);
        List<Long> teamIds = teams.stream().map(Team::getId).toList();
        assertEquals(teamCount, fixture.service.totalsByName(teams, fixture.rows()).byName().size());

        verify(fixture.driversRepository, times(1)).findByTeamIdIn(teamIds);
        verifyNoInteractions(fixture.constructors, fixture.championships, fixture.resultsRepository,
                fixture.sprintsRepository, fixture.penalties);
        verifyNoMoreInteractions(fixture.driversRepository, fixture.resultsRepository, fixture.sprintsRepository,
                fixture.penalties);
    }

    @Test
    void teamProfileLimitsRowsBeforeGroupingAndKeepsRetirementsWithFinishers() {
        BatchFixture fixture = new BatchFixture();
        Team team = fixture.teams.getFirst();
        List<Driver> drivers = fixture.drivers.stream().filter(driver -> driver.getTeam().equals(team)).toList();
        fixture.results.clear();
        for (int raceNumber = 0; raceNumber < 7; raceNumber++) {
            Race race = new Race((long) raceNumber + 1, "Race " + raceNumber, "", "",
                    LocalDateTime.of(2026, 1, 1, 0, 0).plusDays(raceNumber / 2), team.getSeason(), 1);
            for (Driver driver : drivers) {
                fixture.results.add(new Result((long) fixture.results.size() + 1, race, driver,
                        driver == drivers.getFirst() ? new Position(1L, 1, 25) : null, 1, 1));
            }
        }

        TeamInfoDTO actual = fixture.service.getAllInfoTeam(List.of(team));

        assertEquals(4, actual.getLast5Results().size());
        assertEquals(15, actual.getLast5Results().stream().mapToInt(race -> race.getResults().size()).sum());
        assertTrue(actual.getLast5Results().stream().flatMap(race -> race.getResults().stream())
                .anyMatch(result -> result.getPosition() == null));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void teamProfileOrdersRaceRowsLikeRaceResultsIncludingRetirements(int retirementFastlap) {
        BatchFixture fixture = new BatchFixture();
        Team team = fixture.teams.getFirst();
        List<Driver> drivers = List.copyOf(fixture.drivers.subList(0, 3));
        fixture.drivers.clear();
        fixture.drivers.addAll(drivers);
        fixture.results.clear();
        fixture.sprints.clear();
        Race latest = new Race(68L, "Latest", "", "", LocalDateTime.of(2026, 2, 1, 0, 0),
                team.getSeason(), 1);
        Race older = new Race(99L, "Older", "", "", latest.getDateStart().minusDays(1),
                team.getSeason(), 1);
        for (Race race : List.of(older, latest)) {
            long baseId = race.getId() * 10;
            fixture.results.addAll(List.of(
                    new Result(baseId + 1, race, drivers.get(0), null, retirementFastlap, 0),
                    new Result(baseId + 3, race, drivers.get(1), null, 0, 0),
                    new Result(baseId + 2, race, drivers.get(2), new Position(1L, 1, 25), 0, 1)));
        }
        fixture.sprints.add(new Sprint(1L, latest, drivers.get(1), new SprintPosition(1L, 1, 8)));
        ResultMapper mapper = Mappers.getMapper(ResultMapper.class);
        ResultService raceResults = new ResultService(fixture.resultsRepository, fixture.sprintsRepository,
                mapper, Mappers.getMapper(DriverMapper.class), mock(RaceRepository.class),
                fixture.driversRepository, mock(PositionRepository.class));

        TeamInfoDTO profile = fixture.service.getAllInfoTeam(List.of(team));

        assertEquals(58 + 2 * retirementFastlap, profile.getTotalPoints());
        assertEquals(List.of(68L, 99L), profile.getLast5Results().stream()
                .map(result -> result.getRace().getId()).toList());
        for (ResultTeamDTO race : profile.getLast5Results()) {
            ResultTeamDTO expected = raceResults.orderResultsByPointsByTeams(mapper.convertResultsToResultsDTO(
                    fixture.results.stream().filter(result -> result.getRace().getId().equals(race.getRace().getId()))
                            .toList())).getFirst();
            assertEquals(List.of(3L, 1L, 2L), race.getResults().stream()
                    .map(result -> result.getDriver().getId()).toList());
            assertEquals(25 + retirementFastlap, race.getTotalPoints());
            assertEquals(retirementFastlap, race.getHasFastLap());
            assertEquals(1, race.getHasPole());
            assertEquals(expected, race);
        }
    }

    /** Real calculators and mappers; only database access is mocked. */
    private static class BatchFixture {
        final DriverRepository driversRepository = mock(DriverRepository.class);
        final ConstructorRepository constructors = mock(ConstructorRepository.class);
        final ResultRepository resultsRepository = mock(ResultRepository.class);
        final SprintRepository sprintsRepository = mock(SprintRepository.class);
        final PenaltyRepository penalties = mock(PenaltyRepository.class);
        final ChampionshipRepository championships = mock(ChampionshipRepository.class);
        final List<Team> teams = new ArrayList<>();
        final List<Driver> drivers = new ArrayList<>();
        final List<Result> results = new ArrayList<>();
        final List<Sprint> sprints = new ArrayList<>();
        final List<Penalty> penaltyRows = new ArrayList<>();
        final TeamService service;

        DriverService.Rows rows() {
            return DriverService.Rows.from(results, sprints, penaltyRows);
        }

        BatchFixture() {
            TeamMapper teamMapper = Mappers.getMapper(TeamMapper.class);
            DriverMapper driverMapper = Mappers.getMapper(DriverMapper.class);
            ResultMapper resultMapper = Mappers.getMapper(ResultMapper.class);
            DriverService driverCalculator = new DriverService(resultsRepository, championships, penalties,
                    sprintsRepository, driverMapper, resultMapper,
                    new ResultService(resultsRepository, sprintsRepository, resultMapper, driverMapper,
                            mock(RaceRepository.class), driversRepository, mock(PositionRepository.class)), driversRepository);
            service = new TeamService(resultsRepository, sprintsRepository, driversRepository, constructors,
                    teamMapper, driverMapper, resultMapper, driverCalculator, mock(TeamRepository.class));
            for (int seasonNumber = 1; seasonNumber <= 3; seasonNumber++) {
                Season season = new Season((long) seasonNumber, "Season " + seasonNumber, seasonNumber, 2026);
                for (int kind = 0; kind < 5; kind++) {
                    Team team = new Team((long) teams.size() + 1, "Team " + kind, "car", "logo", season);
                    teams.add(team);
                    if (kind == 3) // no drivers
                        continue;
                    for (int number = 0; number < (kind == 0 ? 4 : 1); number++) {
                        Driver driver = new Driver((long) drivers.size() + 1, "Driver " + number, number, "", season, team);
                        drivers.add(driver);
                        if (driver.getId() % 2 == 1) {
                            penaltyRows.add(new Penalty(null, null, driver, "", null, null));
                            penaltyRows.add(new Penalty(null, null, driver, "", null, null));
                        }
                        if (kind == 2) // driver without results
                            continue;
                        Race race = new Race((long) seasonNumber, "Race", "", "",
                                LocalDateTime.of(2026, seasonNumber, 1, 0, 0), season, 1);
                        results.add(new Result((long) results.size() + 1, race, driver,
                                kind == 1 || number == 1 ? null : new Position(1L, number + 1, 25 - number), 1, 1));
                        sprints.add(new Sprint((long) sprints.size() + 1, race, driver,
                                number == 1 ? null : new SprintPosition(1L, 1, 8)));
                    }
                }
            }
            lenient().when(driversRepository.findByTeamIdIn(anyList())).thenAnswer(call -> drivers.stream()
                    .filter(driver -> call.<List<Long>>getArgument(0).contains(driver.getTeam().getId())).toList());
            lenient().when(constructors.countByTeam(anyList())).thenAnswer(call -> teams.stream()
                    .filter(team -> call.<List<Long>>getArgument(0).contains(team.getId()) && team.getId() % 2 == 1)
                    .map(team -> new Object[] { team.getId(), 2L }).toList());
            lenient().when(resultsRepository.findForTeamInfoByDriverIds(anyList())).thenAnswer(call -> results.stream()
                    .filter(result -> call.<List<Long>>getArgument(0).contains(result.getDriver().getId())).toList());
            lenient().when(resultsRepository.findWithRaceAndPositionByDriverIds(anyList())).thenAnswer(call -> results.stream()
                    .filter(result -> call.<List<Long>>getArgument(0).contains(result.getDriver().getId())).toList());
            lenient().when(sprintsRepository.findByDriverIds(anyList())).thenAnswer(call -> sprints.stream()
                    .filter(sprint -> call.<List<Long>>getArgument(0).contains(sprint.getDriver().getId())).toList());
            lenient().when(penalties.findByDriverIds(anyList())).thenAnswer(call ->
                    (int) call.<List<Long>>getArgument(0).stream().filter(id -> id % 2 == 1).count() * 2);
            lenient().when(championships.findByDriverIds(anyList())).thenAnswer(call ->
                    (int) call.<List<Long>>getArgument(0).stream().filter(id -> id % 3 == 0).count());
        }
    }

    @Test
    void getTeamWithDriversDTO_ShouldReturnCorrectPoints() {
        Season season = new Season(1L, "Temp", 1, 2024);
        Team team = new Team(1L, "Team A", "", "", season);
        Driver driver = new Driver(1L, "Driver A", 33, "", season, team);
        Driver driver2 = new Driver(2L, "Driver B", 44, "", season, team);
        List<Driver> drivers = List.of(driver, driver2);

        Result result = new Result(1L, new Race(1L, "Carrera", "", "", LocalDateTime.now(), season, 0), driver,
                new Position(1L, 1, 25), 1, 0);
        Sprint sprint = new Sprint(1L, result.getRace(), driver, new SprintPosition(1L, 1, 8));

        Result result2 = new Result(2L, result.getRace(), driver2, new Position(2L, 2, 18), 0, 0);
        Sprint sprint2 = new Sprint(2L, result.getRace(), driver2, new SprintPosition(2L, 2, 6));

        when(resultRepository.findByDriverIds(anyList())).thenReturn(List.of(result, result2));
        when(sprintRepository.findByDriverIds(anyList())).thenReturn(List.of(sprint, sprint2));

        when(teamMapper.teamToTeamDTO(any())).thenReturn(new TeamDTO(1L, "Team A", "", "", null));
        when(driverMapper.driverToDriverDTO(driver)).thenReturn(new DriverDTO(1L, "Driver A", 33, "", null, null));
        when(driverMapper.driverToDriverDTO(driver2)).thenReturn(new DriverDTO(2L, "Driver B", 44, "", null, null));

        List<TeamWithDriversDTO> response = teamService.getTeamWithDriversDTO(drivers);

        assertEquals(1, response.size());
        TeamWithDriversDTO teamDTO = response.get(0);
        assertEquals(58, teamDTO.getTotalPoints());
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2 })
    void rankingIncludesEveryDriverWithRowsAndItsBreakdownMatchesTheTotal(int seasonNumber) {
        Season season = new Season((long) seasonNumber, "Temp", seasonNumber, 2024);
        Team team = new Team(1L, "Team A", "", "", season);
        Driver first = new Driver(1L, "Driver A", 1, "", season, team);
        Driver second = new Driver(2L, "Driver B", 2, "", season, team);
        Driver third = new Driver(3L, "Driver C", 3, "", season, team);
        Driver absent = new Driver(4L, "Driver D", 4, "", season, team);
        Race race = new Race(1L, "Race", "", "", LocalDateTime.now(), season, 1);
        when(resultRepository.findByDriverIds(anyList())).thenReturn(List.of(
                new Result(1L, race, first, new Position(1L, 3, 15), 0, 0),
                new Result(2L, race, second, new Position(2L, 2, 18), 0, 0),
                new Result(3L, race, third, new Position(3L, 1, 25), 1, 0)));
        when(sprintRepository.findByDriverIds(anyList())).thenReturn(List.of());
        when(teamMapper.teamToTeamDTO(team)).thenReturn(new TeamDTO(1L, "Team A", "", "", null));
        when(driverMapper.driverToDriverDTO(any())).thenAnswer(call -> {
            Driver driver = call.getArgument(0);
            return new DriverDTO(driver.getId(), driver.getName(), driver.getNumber(), "", null, null);
        });

        TeamWithDriversDTO ranking = teamService.getTeamWithDriversDTO(List.of(first, absent, second, third)).get(0);
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(ranking);
        assertTrue(json.has("drivers"));
        assertFalse(json.has("driver1"));
        assertFalse(json.has("driver2"));
        assertEquals(3, json.get("drivers").size());
        assertEquals(3L, json.get("drivers").get(0).get("driver").get("id").asLong());
        int breakdown = 0;
        for (var driver : json.get("drivers")) breakdown += driver.get("totalPoints").asInt();
        assertEquals(59, breakdown);
        assertEquals(ranking.getTotalPoints(), breakdown);
    }

    @Test
    void getAllInfoTeam_ShouldReturnWithDrivers() {
        Season season = new Season(1L, "Temp", 1, 2024);
        Team team = new Team(1L, "Ferrari", "", "", season);
        Driver driver = new Driver(1L, "Carlos", 55, "", season, team);
        Result result = new Result(1L, new Race(1L, "Carrera", "", "", LocalDateTime.now(), season, 0), driver,
                new Position(1L, 1, 25), 1, 1);

        when(driverRepository.findByTeamIdIn(List.of(1L))).thenReturn(List.of(driver));
        when(teamMapper.teamToTeamDTO(team)).thenReturn(new TeamDTO(1L, "Ferrari", "", "", null));
        when(constructorRepository.countByTeam(List.of(1L)))
                .thenReturn(Collections.singletonList(new Object[] {1L, 2L}));
        when(driverService.getAllInfoDriver(List.of(driver)))
                .thenReturn(new DriverInfoDTO(null, 0, 0, 0, 100, 1, 1, null, 0, 0, null, null));

        ResultDTO resultDTO = new ResultDTO();
        resultDTO.setRace(new RaceDTO(1L, "Carrera", "", "", LocalDateTime.now(), null, 0));
        resultDTO.setPosition(new PositionDTO(1L, 1, 25));
        resultDTO.setFastlap(1);
        resultDTO.setPole(1);

        when(resultRepository.findForTeamInfoByDriverIds(anyList())).thenReturn(List.of(result));
        when(resultMapper.convertResultsToResultsDTO(anyList())).thenReturn(List.of(resultDTO));

        TeamInfoDTO info = teamService.getAllInfoTeam(List.of(team));

        assertNotNull(info);
        assertEquals("Ferrari", info.getTeam().getName());
        assertEquals(100, info.getTotalPoints());
        assertEquals(0, info.getFastlaps());
    }

    @Test
    void getAllInfoTeam_EmptyDrivers_ShouldReturnWithoutDriverInfo() {
        Team team = new Team(1L, "Red Bull", "", "", null);

        when(teamMapper.teamToTeamDTO(team)).thenReturn(new TeamDTO(1L, "Red Bull", "", "", null));
        when(constructorRepository.countByTeam(List.of(1L)))
                .thenReturn(Collections.singletonList(new Object[] {1L, 1L}));
        when(driverRepository.findByTeamIdIn(List.of(1L))).thenReturn(Collections.emptyList());
        when(driverService.getAllInfoDriver(Collections.emptyList())).thenReturn(null);

        TeamInfoDTO info = teamService.getAllInfoTeam(List.of(team));

        assertNotNull(info);
        assertEquals("Red Bull", info.getTeam().getName());
        assertEquals(1, info.getConstructors());
    }

    @Test
    void getOverallTeamPositionChanges_ShouldSetCorrectPositionChange() {
        Season season = new Season(1L, "Temp", 1, 2024);
        Team team = new Team(1L, "Team A", "", "", season);
        Driver driver = new Driver(1L, "Driver A", 1, "", season, team);
        Result result = new Result(1L, new Race(1L, "Carrera", "", "", LocalDateTime.now(), season, 0), driver,
                new Position(1L, 1, 25), 1, 0);

        Sprint sprint = new Sprint(1L, result.getRace(), driver, new SprintPosition(1L, 1, 8));

        TeamDTO teamDTO = new TeamDTO(1L, "Team A", "", "", null);
        DriverDTO driverDTO = new DriverDTO(1L, "Driver A", 1, "", null, teamDTO);
        DriverPointsDTO dp = new DriverPointsDTO(driverDTO, 33);

        TeamWithDriversDTO current = new TeamWithDriversDTO(teamDTO, List.of(dp), 33, null, 0);

        when(resultRepository.findByRaceId(1)).thenReturn(List.of(result));
        when(sprintRepository.findPublishedByRaceId(1)).thenReturn(List.of(sprint));

        List<TeamWithDriversDTO> currentRanking = new ArrayList<>();
        currentRanking.add(current);

        teamService.getOverallTeamPositionChanges(currentRanking, 1);

        assertEquals(PositionChange.SAME, current.getPositionChange());
        assertEquals(0, current.getPositionChangeAmount());
    }

}
