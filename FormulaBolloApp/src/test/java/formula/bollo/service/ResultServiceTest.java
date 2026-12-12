package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Position;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.entity.Season;
import formula.bollo.entity.Sprint;
import formula.bollo.entity.SprintPosition;
import formula.bollo.entity.Team;
import formula.bollo.enums.PositionChange;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.DriverPointsDTO;
import formula.bollo.model.PositionDTO;
import formula.bollo.model.RaceDTO;
import formula.bollo.model.ResultDTO;
import formula.bollo.model.ResultTeamDTO;
import formula.bollo.model.SeasonDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.PositionRepository;

@ExtendWith(MockitoExtension.class)
class ResultServiceTest {

    @Mock
    private RaceRepository raceRepository;

    @Mock
    private DriverRepository driverRepository;

    @Mock
    private PositionRepository positionRepository;

    @BeforeEach
    void serverReferences() {
        Season season = new Season(2L, "Season", 2, 2026);
        Mockito.lenient().when(raceRepository.findById(any())).thenAnswer(call ->
                Optional.of(new Race(call.getArgument(0), "GP", "", "", LocalDateTime.now(), season, 0)));
        Mockito.lenient().when(driverRepository.findById(any())).thenAnswer(call ->
                Optional.of(new Driver(call.getArgument(0), "Ana", 1, "", season, null)));
        Mockito.lenient().when(positionRepository.findById(any())).thenAnswer(call ->
                Optional.of(new Position(call.getArgument(0), 1, 25)));
    }

    @InjectMocks
    private ResultService resultService;

    @Mock
    private DriverMapper driverMapper;

    @Mock
    private ResultMapper resultMapper;

    @Mock
    private ResultRepository resultRepository;

    @Mock
    private SprintRepository sprintRepository;

    @Test
    void getTotalResultsPerDriverMergesRecordsWithoutSprints() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);
        DriverDTO driverDTO2 = new DriverDTO(2L, "Avantifer", 2, "", seasonDTO, teamDTO);

        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);
        Driver second = new Driver(2L, "Avantifer", 2, "", season, team);
        Result result = new Result(1L, race, driver, null, 0, 0);

        when(driverMapper.driverToDriverDTO(driver)).thenReturn(driverDTO);
        when(driverMapper.driverToDriverDTO(second)).thenReturn(driverDTO2);
        // The public entry point loads the former seeded 20 and 30 points from results.
        when(resultRepository.findBySeason(2)).thenReturn(List.of(result,
                new Result(2L, race, driver, new Position(2L, 2, 20), 0, 0),
                new Result(3L, race, second, new Position(1L, 1, 30), 0, 0)));

        List<DriverPointsDTO> resultList = resultService.getTotalResultsPerDriver(2);

        assertEquals(1, resultList.size());
        assertEquals(50, resultList.getFirst().getTotalPoints());
        assertEquals(driverDTO, resultList.getFirst().getDriver());
    }

    @Test
    void getTotalResultsSpecificPerDriverIncludesSprintsAndNullPositions() {
        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);
        Position position = new Position(1L, 1, 25);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);

        Result result = new Result(1L, race, driver, position, 1, 1);
        Result result2 = new Result(2L, race, driver, null, 0, 0);

        SprintPosition sprintPosition = new SprintPosition(1L, 1, 8);

        Sprint sprint = new Sprint(1L, race, driver, sprintPosition);
        Sprint sprint2 = new Sprint(2L, race, driver, null);

        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);

        when(driverMapper.driverToDriverDTO(any())).thenReturn(driverDTO);

        when(resultRepository.findBySeasonAndDrivers(2, List.of(1L))).thenReturn(List.of(result, result2));
        when(sprintRepository.findBySeasonAndDrivers(2, List.of(1L))).thenReturn(List.of(sprint, sprint2));
        List<DriverPointsDTO> driverPointsDTOs = resultService.getTotalResultsSpecificPerDriver(2, List.of(1L));

        assertEquals(1, driverPointsDTOs.size());
        assertEquals(34, driverPointsDTOs.getFirst().getTotalPoints());
    }

    @Test
    void getTotalResultsPerDriverResultsEmpty() {
        List<DriverPointsDTO> driverPointsDTOs = resultService.getTotalResultsPerDriver(0);
        assertEquals(0, driverPointsDTOs.size());
    }

    @Test
    void getTotalResultsPerDriverResultsAll() {
        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);
        Position position = new Position(1L, 1, 25);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 1);

        Result result = new Result(1L, race, driver, position, 1, 1);

        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);

        when(driverMapper.driverToDriverDTO(any())).thenReturn(driverDTO);
        when(resultRepository.findPublished()).thenReturn(Arrays.asList(result));
        when(sprintRepository.findPublished()).thenReturn(List.of(
                new Sprint(1L, race, driver, new SprintPosition(1L, 1, 8))));

        List<DriverPointsDTO> driverPointsDTOs = resultService.getTotalResultsPerDriver(0);

        assertEquals(1, driverPointsDTOs.size());
        assertEquals(34, driverPointsDTOs.getFirst().getTotalPoints());
        Mockito.verify(sprintRepository).findPublished();
        Mockito.verify(sprintRepository, Mockito.never()).findAll();
    }

    @Test
    void getTotalResultsPerDriver() {
        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Team team2 = new Team(2L, "Red Bull", "", "", season);

        Driver driver1 = new Driver(1L, "Avantifer", 2, "", season, team);
        Driver driver2 = new Driver(2L, "Bubapu", 5, "", season, team2);

        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);
        Position position = new Position(1L, 1, 25);

        Result result1 = new Result(1L, race, driver1, position, 0, 0);
        Result result2 = new Result(2L, race, driver2, position, 0, 0);

        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        TeamDTO teamDTO2 = new TeamDTO(2L, "Red Bull", "", "", seasonDTO);

        DriverDTO driverDTO1 = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);
        DriverDTO driverDTO2 = new DriverDTO(2L, "Bubapu", 5, "", seasonDTO, teamDTO2);

        when(driverMapper.driverToDriverDTO(any())).thenReturn(driverDTO1).thenReturn(driverDTO2);
        when(resultRepository.findBySeason(anyInt())).thenReturn(Arrays.asList(result1, result2));
        when(sprintRepository.findBySeason(anyInt())).thenReturn(Collections.emptyList());

        List<DriverPointsDTO> result = resultService.getTotalResultsPerDriver(2);

        assertEquals(2, result.size());
        assertEquals(25, result.get(0).getTotalPoints());
        assertEquals(25, result.get(1).getTotalPoints());
    }

    @Test
    void getTotalResultsSpecificPerDriverEmpty() {
        List<DriverPointsDTO> driverPointsDTOs = resultService.getTotalResultsSpecificPerDriver(0,
                Arrays.asList(1L, 2L));

        assertEquals(0, driverPointsDTOs.size());
    }

    @Test
    void getTotalResultsSpecificPerDriver() {
        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Team team2 = new Team(2L, "Ferrari", "", "", season);

        Driver driver1 = new Driver(1L, "Bubapu", 55, "", season, team);
        Driver driver2 = new Driver(2L, "Fernando", 14, "", season, team2);
        Position position = new Position(1L, 1, 25);

        Race race = new Race(1L, "España", "", "", LocalDateTime.now(), season, 0);
        Result result1 = new Result(1L, race, driver1, position, 0, 0);
        Result result2 = new Result(2L, race, driver2, position, 0, 0);

        Sprint sprint = new Sprint(1L, race, driver1, new SprintPosition(1L, 1, 8));
        Sprint sprint2 = new Sprint(2L, race, driver2, new SprintPosition(2L, 1, 6));

        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        TeamDTO teamDTO2 = new TeamDTO(2L, "Ferrari", "", "", seasonDTO);

        DriverDTO driverDTO1 = new DriverDTO(1L, "Bubapu", 55, "", seasonDTO, teamDTO);
        DriverDTO driverDTO2 = new DriverDTO(2L, "Fernando", 14, "", seasonDTO, teamDTO2);

        when(driverMapper.driverToDriverDTO(any())).thenReturn(driverDTO1).thenReturn(driverDTO2).thenReturn(driverDTO1)
                .thenReturn(driverDTO2);
        when(resultRepository.findBySeasonAndDrivers(eq(2), any())).thenReturn(List.of(result1, result2));
        when(sprintRepository.findBySeasonAndDrivers(eq(2), any())).thenReturn(List.of(sprint, sprint2));

        List<DriverPointsDTO> result = resultService.getTotalResultsSpecificPerDriver(2, List.of(1L, 2L));

        assertEquals(2, result.size());
    }

    @Test
    void getTotalResultsSpecificPerDriverSameDriverName() {
        Season season = new Season(2L, "Season", 2, 2026);
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Season", 2, "2026");
        Driver first = new Driver(1L, "Avantifer", 14, "", season, null);
        Driver second = new Driver(2L, "Avantifer", 14, "", season, null);
        Race race = new Race(1L, "Test", "", "", LocalDateTime.now(), season, 1);
        when(driverMapper.driverToDriverDTO(first)).thenReturn(new DriverDTO(1L, "Avantifer", 14, "", seasonDTO, null));
        when(driverMapper.driverToDriverDTO(second)).thenReturn(new DriverDTO(2L, "Avantifer", 14, "", seasonDTO, null));
        when(resultRepository.findBySeasonAndDrivers(2, List.of(1L, 2L))).thenReturn(List.of(
                new Result(1L, race, first, new Position(1L, 1, 30), 0, 0),
                new Result(2L, race, second, new Position(2L, 2, 20), 0, 0)));
        when(sprintRepository.findBySeasonAndDrivers(2, List.of(1L, 2L))).thenReturn(List.of());

        List<DriverPointsDTO> result = resultService.getTotalResultsSpecificPerDriver(2, List.of(1L, 2L));

        assertEquals(1, result.size());
        assertEquals(50, result.getFirst().getTotalPoints());
        assertEquals(1, result.getFirst().getRank());
    }

    @Test
    void orderResultsByPoints() {
        PositionDTO pos1 = new PositionDTO(1L, 1, 25);
        PositionDTO pos2 = new PositionDTO(2L, 2, 18);

        ResultDTO result1 = new ResultDTO();
        result1.setPosition(pos1);
        ResultDTO result2 = new ResultDTO();
        result2.setPosition(pos2);
        ResultDTO result3 = new ResultDTO();

        List<ResultDTO> input = new ArrayList<>(List.of(result1, result2, result3));

        List<ResultDTO> resultDTOs = resultService.orderResultsByPoints(input);

        assertNull(resultDTOs.get(2).getPosition());
    }

    @Test
    void orderResultsByPointsByTeams() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO team1 = new TeamDTO(1L, "Ferrari", "", "", seasonDTO);
        TeamDTO team2 = new TeamDTO(2L, "Red Bull", "", "", seasonDTO);

        DriverDTO driver1 = new DriverDTO(1L, "Avantifer", 0, "", seasonDTO, team1);
        DriverDTO driver2 = new DriverDTO(2L, "Bubapu", 0, "", seasonDTO, team2);

        RaceDTO race = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), null, 0);
        PositionDTO pos1 = new PositionDTO(1L, 1, 25);
        PositionDTO pos2 = new PositionDTO(2L, 2, 18);

        ResultDTO result1 = new ResultDTO(1L, race, driver1, pos1, 1, 1);
        ResultDTO result2 = new ResultDTO(2L, race, driver2, pos2, 0, 1);
        ResultDTO result3 = new ResultDTO(3L, race, driver1, null, 0, 0);

        List<ResultTeamDTO> result = resultService.orderResultsByPointsByTeams(List.of(result1, result2, result3));

        assertEquals(2, result.size());
    }

    @Test
    void teamRaceBreakdownIncludesThreeDriversOrderedByPointsThenId() {
        TeamDTO team = new TeamDTO(1L, "Team", "", "", null);
        RaceDTO race = new RaceDTO(1L, "Race", "", "", LocalDateTime.now(), null, 1);
        DriverDTO first = new DriverDTO(1L, "First", 1, "", null, team);
        DriverDTO second = new DriverDTO(2L, "Second", 2, "", null, team);
        DriverDTO third = new DriverDTO(3L, "Third", 3, "", null, team);
        List<ResultDTO> rows = List.of(
                new ResultDTO(3L, race, third, new PositionDTO(2L, 2, 18), 0, 0),
                new ResultDTO(2L, race, second, new PositionDTO(3L, 3, 18), 0, 0),
                new ResultDTO(1L, race, first, new PositionDTO(1L, 1, 25), 1, 0));

        ResultTeamDTO result = resultService.orderResultsByPointsByTeams(rows).get(0);

        assertEquals(List.of(1L, 2L, 3L), result.getResults().stream().map(row -> row.getDriver().getId()).toList());
        assertEquals(62, result.getTotalPoints());
        assertEquals(result.getTotalPoints(), result.getResults().stream()
                .mapToInt(formula.bollo.utils.ResultPoints::calculate).sum());
    }

    @Test
    void saveResultsEmpty() {
        ResponseEntity<String> response = resultService.saveResults(Collections.emptyList());
        assertEquals("No hay resultados", response.getBody());
    }

    @Test
    void saveResults() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO team = new TeamDTO(1L, "Ferrari", "", "", seasonDTO);
        DriverDTO driver = new DriverDTO(1L, "Avantifer", 0, "", seasonDTO, team);
        RaceDTO race = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);
        PositionDTO pos = new PositionDTO(1L, 1, 25);

        ResultDTO result = new ResultDTO(1L, race, driver, pos, 1, 1);

        List<Result> existing = List.of(new Result());

        when(resultRepository.findByRaceId(1)).thenReturn(existing);
        when(resultMapper.convertResultsDTOToResults(any())).thenReturn(List.of(new Result()));

        ResponseEntity<String> response = resultService.saveResults(List.of(result));

        assertEquals("Resultados guardados correctamente", response.getBody());
    }

    @Test
    void saveResultsReinsertsAsNewRows() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO team = new TeamDTO(1L, "Ferrari", "", "", seasonDTO);
        DriverDTO driver = new DriverDTO(1L, "Avantifer", 0, "", seasonDTO, team);
        RaceDTO race = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);
        ResultDTO result = new ResultDTO(7L, race, driver, new PositionDTO(1L, 1, 25), 1, 1);

        Result converted = new Result();
        converted.setId(7L);
        when(resultRepository.findByRaceId(1)).thenReturn(List.of(new Result()));
        when(resultMapper.convertResultsDTOToResults(any())).thenReturn(List.of(converted));

        resultService.saveResults(List.of(result));

        org.mockito.ArgumentCaptor<List<Result>> saved = org.mockito.ArgumentCaptor.forClass(List.class);
        org.mockito.InOrder writes = org.mockito.Mockito.inOrder(resultRepository);
        writes.verify(resultRepository).deleteAll(org.mockito.ArgumentMatchers.anyList());
        writes.verify(resultRepository).flush();
        writes.verify(resultRepository).saveAllAndFlush(saved.capture());
        // Las filas antiguas se borran antes: conservar el id haría fallar el merge en Hibernate 7.
        org.junit.jupiter.api.Assertions.assertNull(saved.getValue().get(0).getId());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void saveResultsTranslatesPersistenceConflicts(boolean concurrencyFailure) {
        List<ResultDTO> batch = validResultBatch();
        List<Result> mapped = List.of(new Result());
        when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(mapped);
        RuntimeException failure = concurrencyFailure
                ? new ConcurrencyFailureException("SQL deadlock details")
                : new DataIntegrityViolationException("SQL constraint details");
        when(resultRepository.saveAllAndFlush(mapped)).thenThrow(failure);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> resultService.saveResults(batch));

        assertEquals(409, error.getStatusCode().value());
        assertEquals("Otro guardado simultáneo ha modificado esta carrera. Vuelve a intentarlo", error.getReason());
        Mockito.verify(resultRepository).saveAllAndFlush(mapped);
    }

    @Test
    void saveResultsPropagatesUnrelatedFailures() {
        List<ResultDTO> batch = validResultBatch();
        List<Result> mapped = List.of(new Result());
        when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(mapped);
        RuntimeException failure = new IllegalStateException("unexpected");
        when(resultRepository.saveAllAndFlush(mapped)).thenThrow(failure);

        assertSame(failure, assertThrows(RuntimeException.class, () -> resultService.saveResults(batch)));
    }

    private List<ResultDTO> validResultBatch() {
        SeasonDTO season = new SeasonDTO(2L, "Season", 2, "2026");
        RaceDTO race = new RaceDTO(5L, "GP", "", "", LocalDateTime.of(2026, 1, 1, 12, 0), season, 1);
        DriverDTO driver = new DriverDTO(1L, "Ana", 1, "", season, null);
        return List.of(new ResultDTO(null, race, driver, null, 0, 0));
    }

    @Test
    void getOverallPositionChanges() {
        Season season = new Season(1L, "Temporada 1", 1, 2024);
        Race race = new Race(1L, "España", "", "", LocalDateTime.now(), season, 0);
        Team team = new Team(1L, "Haas", "", "", season);

        Driver driver = new Driver(1L, "Avantifer", 14, "", season, team);
        Driver driver1 = new Driver(2L, "Bubapu", 33, "", season, team);
        Driver driver2 = new Driver(3L, "AlbertoMD", 44, "", season, team);

        SeasonDTO seasonDTO = new SeasonDTO(1L, "Temporada 1", 1, "2024");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 14, "", seasonDTO, teamDTO);
        DriverDTO driverDTO1 = new DriverDTO(2L, "Bubapu", 33, "", seasonDTO, teamDTO);
        DriverDTO driverDTO2 = new DriverDTO(3L, "AlbertoMD", 44, "", seasonDTO, teamDTO);

        Position position = new Position(1L, 1, 25);
        Position position2 = new Position(2L, 2, 18);

        Result result = new Result(1L, race, driver, position, 1, 0);
        Result result1 = new Result(2L, race, driver1, position2, 0, 0);
        Result result2 = new Result(3L, race, driver2, null, 0, 0);

        SprintPosition sprintPosition = new SprintPosition(1L, 1, 8);
        Sprint sprint = new Sprint(1L, race, driver1, sprintPosition);
        Sprint sprint1 = new Sprint(2L, race, driver2, null);

        when(resultRepository.findByRaceId(1)).thenReturn(List.of(result, result1, result2));
        when(sprintRepository.findPublishedByRaceId(1)).thenReturn(List.of(sprint, sprint1));

        when(driverMapper.driverToDriverDTO(driver)).thenReturn(driverDTO);
        when(driverMapper.driverToDriverDTO(driver1)).thenReturn(driverDTO1);
        when(driverMapper.driverToDriverDTO(driver2)).thenReturn(driverDTO2);
        // Points accumulated before this race: 4, 19, 15. Latest race and sprint
        // produce totals 30, 45, 15, moving Avantifer up and AlbertoMD down.
        Race previous = new Race(2L, "Previous", "", "", race.getDateStart().minusDays(1), season, 1);
        when(resultRepository.findBySeason(1)).thenReturn(List.of(
                new Result(4L, previous, driver, new Position(4L, 4, 4), 0, 0),
                new Result(5L, previous, driver1, new Position(5L, 5, 19), 0, 0),
                new Result(6L, previous, driver2, new Position(6L, 6, 15), 0, 0),
                result, result1, result2));
        when(sprintRepository.findBySeason(1)).thenReturn(List.of(sprint, sprint1));
        List<DriverPointsDTO> list = resultService.getTotalResultsPerDriver(1);
        assertEquals(List.of(2L, 1L, 3L), list.stream().map(entry -> entry.getDriver().getId()).toList());
        assertEquals(List.of(45, 30, 15), list.stream().map(DriverPointsDTO::getTotalPoints).toList());
        DriverPointsDTO first = list.stream().filter(entry -> entry.getDriver().equals(driverDTO)).findFirst().orElseThrow();
        DriverPointsDTO second = list.stream().filter(entry -> entry.getDriver().equals(driverDTO1)).findFirst().orElseThrow();
        DriverPointsDTO third = list.stream().filter(entry -> entry.getDriver().equals(driverDTO2)).findFirst().orElseThrow();

        assertEquals(1, first.getPositionChangeAmount());
        assertEquals(PositionChange.ADVANCED, first.getPositionChange());
        assertEquals(0, second.getPositionChangeAmount());
        assertEquals(PositionChange.SAME, second.getPositionChange());
        assertEquals(1, third.getPositionChangeAmount());
        assertEquals(PositionChange.DROPPED, third.getPositionChange());
    }

    @Test
    void getOverallPositionChangesSame() {
        Season season = new Season(1L, "Temporada 1", 1, 2024);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);
        Team team = new Team(1L, "Haas", "", "", season);
        Position position = new Position(1L, 1, 25);
        Driver driver = new Driver(1L, "Avantifer", 14, "", season, team);

        SeasonDTO seasonDTO = new SeasonDTO(1L, "Temporada 1", 1, "2024");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 14, "", seasonDTO, teamDTO);

        Result result = new Result(1L, race, driver, position, 0, 0);

        when(resultRepository.findByRaceId(1)).thenReturn(List.of(result));
        when(sprintRepository.findPublishedByRaceId(1)).thenReturn(Collections.emptyList());

        when(driverMapper.driverToDriverDTO(driver)).thenReturn(driverDTO);
        when(resultRepository.findBySeason(1)).thenReturn(List.of(result));
        List<DriverPointsDTO> list = resultService.getTotalResultsPerDriver(1);

        assertEquals(PositionChange.SAME, list.get(0).getPositionChange());
        assertEquals(0, list.get(0).getPositionChangeAmount());
    }

    @Test
    void latestRaceUsesDateThenIdWithUnorderedResults() {
        Season season = new Season(1L, "Season", 1, 2026);
        Driver driver = new Driver(1L, "Driver", 1, "", season, null);
        LocalDateTime date = LocalDateTime.of(2026, 2, 1, 0, 0);
        Race latest = new Race(3L, "Latest", "", "", date, season, 1);
        Race tied = new Race(2L, "Tied", "", "", date, season, 1);
        Race older = new Race(99L, "Older", "", "", date.minusDays(1), season, 1);
        SeasonDTO dtoSeason = new SeasonDTO(1L, "Season", 1, "2026");
        when(driverMapper.driverToDriverDTO(driver)).thenReturn(new DriverDTO(1L, "Driver", 1, "", dtoSeason, null));
        List<Result> unordered = List.of(new Result(1L, latest, driver, null, 0, 0),
                new Result(2L, tied, driver, null, 0, 0), new Result(3L, older, driver, null, 0, 0));

        when(resultRepository.findBySeason(1)).thenReturn(unordered);
        resultService.getTotalResultsPerDriver(1);

        Mockito.verify(resultRepository).findByRaceId(3);
        Mockito.verify(sprintRepository).findPublishedByRaceId(3);
    }
}
