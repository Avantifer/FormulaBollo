package formula.bollo.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.time.LocalDateTime;
import java.util.stream.LongStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.config.ResponseStatusExceptionHandler;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.entity.Result;
import formula.bollo.entity.Season;
import formula.bollo.repository.SeasonRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.model.*;
import formula.bollo.repository.ResultRepository;
import formula.bollo.service.RaceCloseService;
import formula.bollo.service.ResultService;
import formula.bollo.service.ResultsVersionService;
import tools.jackson.databind.json.JsonMapper;

class ResultControllerTest {
    private final ResultRepository repository = mock(ResultRepository.class);
    private final ResultMapper mapper = mock(ResultMapper.class);
    private final ResultService service = mock(ResultService.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final SeasonRepository seasons = mock(SeasonRepository.class);
    private final RaceCloseService raceCloseService = mock(RaceCloseService.class);
    private final ResultsVersionService versions = mock(ResultsVersionService.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        when(seasons.findByNumber(1)).thenReturn(new Season());
        when(drivers.countByIdIn(anyList())).thenAnswer(call -> (long) ((List<?>) call.getArgument(0)).size());
        mvc = MockMvcBuilders.standaloneSetup(new ResultController(repository, mapper, service,
                new StatisticsRequestValidator(seasons, drivers), raceCloseService, versions))
                .setControllerAdvice(new ResponseStatusExceptionHandler()).build();
    }

    @Test
    void totalDriverResultsLimitReturnsTheFirstDriversWithoutChangingTheFullList() throws Exception {
        List<DriverPointsDTO> full = List.of(
                new DriverPointsDTO(new DriverDTO(1L, "Ana", 1, "", null, null), 50),
                new DriverPointsDTO(new DriverDTO(2L, "Bea", 2, "", null, null), 30));
        when(service.getTotalResultsPerDriver(1)).thenReturn(full);

        mvc.perform(get("/results/totalPerDriver").param("season", "1").param("numResults", "1"))
                .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(List.of(full.getFirst()))));
        for (String limit : List.of("10", String.valueOf(Integer.MAX_VALUE))) {
            mvc.perform(get("/results/totalPerDriver").param("season", "1").param("numResults", limit))
                    .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(full)));
        }
        mvc.perform(get("/results/totalPerDriver").param("season", "1").param("numResults", "0"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/results/totalPerDriver").param("season", "1"))
                .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(full)));
    }

    @Test
    void allSeasonsCanReturnAnEmptyRankingWithALimit() throws Exception {
        mvc.perform(get("/results/totalPerDriver").param("season", "0").param("numResults", "10"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verifyNoInteractions(seasons);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 999})
    void negativeResultLimitIsBadRequestBeforeReadingResults(int season) throws Exception {
        mvc.perform(get("/results/totalPerDriver").param("season", String.valueOf(season)).param("numResults", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("El numero de resultados no puede ser negativo"));
        verifyNoInteractions(service, repository, mapper, seasons, drivers);
    }

    @Test
    void invalidSeasonsAreRejectedBeforeReadingTotalDriverResults() throws Exception {
        mvc.perform(get("/results/totalPerDriver").param("season", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/results/totalPerDriver").param("season", "999"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(service, repository, mapper, drivers);
    }

    @Test
    void fiftyOneDriversAreRejectedBeforeCallingTheService() throws Exception {
        mvc.perform(post("/results/totalPerSpecificDrivers").param("season", "1")
                .contentType("application/json").content(json.writeValueAsString(ids(51))))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith("text/plain"))
                .andExpect(content().string("Demasiados pilotos en la consulta"));
        verifyNoInteractions(service, repository, mapper);
    }

    @Test
    void driverIdsAreSortedBeforeRequestingResults() throws Exception {
        mvc.perform(post("/results/totalPerSpecificDrivers").param("season", "0")
                .contentType("application/json").content("[2,1]"))
                .andExpect(status().isOk());
        verify(service).getTotalResultsSpecificPerDriver(0, List.of(1L, 2L));
    }

    @Test
    void fiftyDriversAreAccepted() throws Exception {
        List<Long> ids = ids(50);
        when(service.getTotalResultsSpecificPerDriver(1, ids)).thenReturn(List.of());

        mvc.perform(post("/results/totalPerSpecificDrivers").param("season", "1")
                .contentType("application/json").content(json.writeValueAsString(ids)))
                .andExpect(status().isOk()).andExpect(content().json("[]"));

        verify(service).getTotalResultsSpecificPerDriver(1, ids);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "null", ""})
    void emptyOrNullListsReturnEmptyResultsWithoutCallingTheService(String body) throws Exception {
        mvc.perform(post("/results/totalPerSpecificDrivers").param("season", "1")
                .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        verifyNoInteractions(service, repository, mapper);
    }

    @Test
    void nullDriverIsRejectedBeforeCallingTheService() throws Exception {
        mvc.perform(post("/results/totalPerSpecificDrivers").param("season", "1")
                .contentType("application/json").content("[1,null]"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string("Demasiados pilotos en la consulta"));
        verifyNoInteractions(service, repository, mapper);
    }

    private List<Long> ids(int count) {
        return LongStream.rangeClosed(1, count).boxed().toList();
    }

    @Test
    void deleteDelegatesTheRequestedRace() throws Exception {
        when(raceCloseService.reopenRace(5)).thenReturn(ResponseEntity.ok("Resultados borrados correctamente"));

        mvc.perform(delete("/results/delete").param("raceId", "5"))
                .andExpect(status().isOk()).andExpect(content().string("Resultados borrados correctamente"));

        verify(raceCloseService).reopenRace(5);
        verifyNoInteractions(service, repository, mapper);
    }

    @Test
    void raceByPilotsReadsMapsAndOrdersTheRequestedRace() throws Exception {
        List<Result> rows = List.of(new Result(null, null, new formula.bollo.entity.Driver(3L, "Ana", 3, "", null, null), null, 0, 0));
        List<ResultDTO> mapped = validBatch();
        when(repository.findByRaceId(5)).thenReturn(rows);
        when(mapper.convertResultsToResultsDTO(rows)).thenReturn(mapped);
        when(service.orderResultsByPoints(mapped)).thenReturn(mapped);
        when(versions.results(5, rows)).thenReturn("version");

        mvc.perform(get("/results/raceByPilots").param("raceId", "5"))
                .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(mapped)))
                .andExpect(header().string("X-Results-Version", "version"));

        var calls = inOrder(repository, mapper, service);
        calls.verify(repository).findByRaceId(5);
        calls.verify(mapper).convertResultsToResultsDTO(rows);
        calls.verify(service).orderResultsByPoints(mapped);
    }

    @Test
    void raceByTeamsReadsMapsAndGroupsTheRequestedRace() throws Exception {
        List<Result> rows = List.of(new Result());
        List<ResultDTO> mapped = validBatch();
        List<ResultTeamDTO> teams = List.of(new ResultTeamDTO(mapped.getFirst().getRace(), mapped, 26, 1, 1));
        when(repository.findByRaceId(5)).thenReturn(rows);
        when(mapper.convertResultsToResultsDTO(rows)).thenReturn(mapped);
        when(service.orderResultsByPointsByTeams(mapped)).thenReturn(teams);

        mvc.perform(get("/results/raceByTeams").param("raceId", "5"))
                .andExpect(status().isOk()).andExpect(content().json(json.writeValueAsString(teams)));

        var calls = inOrder(repository, mapper, service);
        calls.verify(repository).findByRaceId(5);
        calls.verify(mapper).convertResultsToResultsDTO(rows);
        calls.verify(service).orderResultsByPointsByTeams(mapped);
    }

    private List<ResultDTO> validBatch() {
        SeasonDTO season = new SeasonDTO(2L, "Season", 2, "2026");
        RaceDTO race = new RaceDTO(5L, "GP", "", "", LocalDateTime.of(2026, 1, 1, 12, 0), season, 1);
        TeamDTO team = new TeamDTO(1L, "Team", "", "", season);
        DriverDTO driver = new DriverDTO(3L, "Ana", 3, "", season, team);
        return List.of(new ResultDTO(null, race, driver, new PositionDTO(1L, 1, 25), 1, 1));
    }
}
