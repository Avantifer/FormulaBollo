package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.*;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.SprintMapper;
import formula.bollo.model.*;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.PositionRepository;
import formula.bollo.repository.SprintPositionRepository;

class ResultBatchValidationTest {
    private final RaceRepository races = mock(RaceRepository.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private final PositionRepository positions = mock(PositionRepository.class);
    private final SprintPositionRepository sprintPositions = mock(SprintPositionRepository.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final SprintRepository sprints = mock(SprintRepository.class);
    private final ResultMapper resultMapper = mock(ResultMapper.class);
    private final SprintMapper sprintMapper = mock(SprintMapper.class);
    private final ResultService resultService = new ResultService(results, sprints, resultMapper,
            mock(DriverMapper.class), races, drivers, positions);
    private final SprintService sprintService = new SprintService(sprints, sprintMapper,
            mock(ResultsVersionService.class), races, drivers, sprintPositions);

    @BeforeEach
    void serverReferences() {
        Season season = new Season(1L, "Season", 1, 2026);
        when(races.findById(any())).thenAnswer(call ->
                Optional.of(new Race(call.getArgument(0), "GP", "", "", LocalDateTime.now(), season, 0)));
        when(drivers.findById(any())).thenAnswer(call ->
                Optional.of(new Driver(call.getArgument(0), "Driver", 1, "", season, null)));
        when(positions.findById(any())).thenAnswer(call -> {
            long id = call.getArgument(0);
            int number = (int) id - 9;
            return Optional.of(new Position(id, number, List.of(25, 18, 15, 12, 10, 8).get(number - 1)));
        });
        when(drivers.findAllById(any())).thenAnswer(call -> call.<List<Long>>getArgument(0).stream()
                .map(id -> new Driver(id, "Driver", 1, "", season, null)).toList());
        when(sprintPositions.findAllById(any())).thenAnswer(call -> call.<List<Long>>getArgument(0).stream()
                .map(id -> new SprintPosition(id, id.intValue() - 10, 19 - id.intValue())).toList());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void differentPositionIdsWithSameServerNumberAreRejected(boolean sprint) {
        doReturn(Optional.of(new Position(11L, 1, 25))).when(positions).findById(11L);
        doReturn(List.of(new SprintPosition(11L, 1, 8), new SprintPosition(12L, 1, 8)))
                .when(sprintPositions).findAllById(any());
        assertInvalidServerBatch(sprint);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anotherSeasonDriverCannotBeDisguisedByDto(boolean sprint) {
        when(drivers.findById(2L)).thenReturn(Optional.of(new Driver(
                2L, "Other", 2, "", new Season(9L, "Other", 9, 2025), null)));
        doReturn(List.of(
                new Driver(1L, "Driver", 1, "", new Season(1L, "Season", 1, 2026), null),
                new Driver(2L, "Other", 2, "", new Season(9L, "Other", 9, 2025), null)))
                .when(drivers).findAllById(any());
        assertInvalidServerBatch(sprint);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void missingServerPositionIsRejected(boolean sprint) {
        doReturn(Optional.empty()).when(positions).findById(10L);
        doReturn(List.of(new SprintPosition(12L, 2, 7))).when(sprintPositions).findAllById(any());
        assertInvalidServerBatch(sprint);
    }

    @ParameterizedTest
    @ValueSource(ints = {20, 40})
    void fullScoringTableAcceptsArbitraryClientPoints(int tableOffset) {
        List<Integer> points = tableOffset == 20
                ? List.of(50, 40, 32, 26, 22, 20, 18, 16, 14, 12, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1)
                : List.of(25, 20, 16, 13, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2, 1, 0, 0, 0, 0, 0);
        List<ResultDTO> batch = java.util.stream.LongStream.rangeClosed(1, 20)
                .mapToObj(ResultBatchValidationTest::result).toList();
        for (int i = 0; i < batch.size(); i++) {
            long id = tableOffset + i + 1;
            batch.get(i).setPosition(new PositionDTO(id, i + 1, i % 2 == 0 ? 0 : -100));
            doReturn(Optional.of(new Position(id, i + 1, points.get(i))))
                    .when(positions).findById(id);
        }
        List<Result> mapped = batch.stream().map(dto -> new Result()).toList();
        when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(mapped);

        assertEquals(200, resultService.saveResults(batch).getStatusCode().value());
        verify(results).saveAllAndFlush(mapped);
        for (int i = 0; i < mapped.size(); i++) {
            assertEquals(tableOffset + i + 1L, mapped.get(i).getPosition().getId());
            assertEquals(points.get(i).intValue(), mapped.get(i).getPosition().getPoints());
        }
    }

    @Test
    void mixedScoringTablesAreRejected() {
        doReturn(Optional.of(new Position(1L, 1, 25))).when(positions).findById(1L);
        doReturn(Optional.of(new Position(2L, 2, 18))).when(positions).findById(2L);
        doReturn(Optional.of(new Position(43L, 3, 16))).when(positions).findById(43L);
        List<ResultDTO> batch = List.of(result(1L), result(2L), result(3L));
        batch.get(0).setPosition(new PositionDTO(1L, 1, 0));
        batch.get(1).setPosition(new PositionDTO(2L, 2, 0));
        batch.get(2).setPosition(new PositionDTO(43L, 3, 0));
        when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(List.of(
                new Result(), new Result(), new Result()));

        assertEquals(400, resultService.saveResults(batch).getStatusCode().value());
        verifyNoInteractions(results, sprints);
    }

    private void assertInvalidServerBatch(boolean sprint) {
        List<ResultDTO> batch = List.of(result(1L), result(2L));
        batch.getFirst().setPosition(new PositionDTO(10L, 1, 0));
        batch.getLast().setPosition(new PositionDTO(11L, 2, 0));
        if (sprint) {
            List<SprintDTO> input = List.of(
                    new SprintDTO(null, batch.getFirst().getRace(), batch.getFirst().getDriver(), new SprintPositionDTO(11L, 1, 0)),
                    new SprintDTO(null, batch.getLast().getRace(), batch.getLast().getDriver(), new SprintPositionDTO(12L, 2, 0)));
            when(sprintMapper.convertSprintsDTOToSprints(input)).thenReturn(List.of(
                    new Sprint(), new Sprint()));
            assertEquals(400, sprintService.saveSprints(input, "version").getStatusCode().value());
        } else {
            when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(List.of(
                    new Result(), new Result()));
            assertEquals(400, resultService.saveResults(batch).getStatusCode().value());
        }
        verifyNoInteractions(results, sprints);
    }

    static Stream<Consumer<ResultDTO>> invalidEntries() {
        return Stream.of(
                result -> result.setRace(null),
                result -> result.getRace().setId(null),
                result -> result.getRace().setSeason(null),
                result -> result.setDriver(null),
                result -> result.getDriver().setId(null),
                result -> result.getDriver().setSeason(null),
                result -> result.getDriver().getSeason().setId(9L),
                result -> result.getRace().setId(9L),
                result -> result.getRace().getSeason().setId(9L),
                result -> result.getDriver().setId(1L),
                result -> result.setPosition(new PositionDTO()));
    }

    private static ResultDTO result(long driverId) {
        SeasonDTO season = new SeasonDTO(1L, "Season", 1, "2026");
        RaceDTO race = new RaceDTO(1L, "Race", "", "", LocalDateTime.now(), season, 1);
        DriverDTO driver = new DriverDTO(driverId, "Driver", 1, "", new SeasonDTO(1L, "Season", 1, "2026"), null);
        return new ResultDTO(null, race, driver, null, 0, 0);
    }

    static Stream<Arguments> invalidScoringBatches() {
        return Stream.of(
                Arguments.of("repeated position id", (Consumer<List<ResultDTO>>) batch -> {
                    batch.get(0).setPosition(new PositionDTO(7L, 1, 25));
                    batch.get(2).setPosition(new PositionDTO(7L, 1, 25));
                }),
                Arguments.of("two poles including a DNF", (Consumer<List<ResultDTO>>) batch -> {
                    batch.get(0).setPole(1);
                    batch.get(2).setPole(1);
                }),
                Arguments.of("two fast laps including a DNF", (Consumer<List<ResultDTO>>) batch -> {
                    batch.get(0).setFastlap(1);
                    batch.get(2).setFastlap(1);
                }),
                Arguments.of("negative pole", (Consumer<List<ResultDTO>>) batch -> batch.get(2).setPole(-1)),
                Arguments.of("pole above one", (Consumer<List<ResultDTO>>) batch -> batch.get(2).setPole(2)),
                Arguments.of("negative fast lap", (Consumer<List<ResultDTO>>) batch -> batch.get(2).setFastlap(-1)),
                Arguments.of("fast lap above one", (Consumer<List<ResultDTO>>) batch -> batch.get(2).setFastlap(2)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidScoringBatches")
    void invalidScoringBatchReturns400WithoutReplacingExistingResults(String reason,
            Consumer<List<ResultDTO>> invalidate) {
        List<ResultDTO> batch = List.of(result(1L), result(2L), result(3L));
        batch.get(0).setPosition(new PositionDTO(1L, 1, 25));
        batch.get(1).setPosition(new PositionDTO(2L, 2, 18));
        invalidate.accept(batch);
        when(results.findByRaceId(1)).thenReturn(List.of(new Result()));

        var response = resultService.saveResults(batch);

        assertAll(reason,
                () -> assertEquals(400, response.getStatusCode().value()),
                () -> verifyNoInteractions(results, resultMapper));
    }

    @Test
    void repeatedSprintPositionIdReturns400WithoutReplacingExistingSprints() {
        List<SprintDTO> batch = List.of(
                new SprintDTO(null, result(1L).getRace(), result(1L).getDriver(), new SprintPositionDTO(8L, 1, 8)),
                new SprintDTO(null, result(2L).getRace(), result(2L).getDriver(), null),
                new SprintDTO(null, result(3L).getRace(), result(3L).getDriver(), new SprintPositionDTO(8L, 1, 8)));
        when(sprints.findByRaceId(1)).thenReturn(List.of(new Sprint()));

        var response = sprintService.saveSprints(batch, "version");

        assertAll(
                () -> assertEquals(400, response.getStatusCode().value()),
                () -> verifyNoInteractions(sprints, sprintMapper));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fullResultBatchAcceptsDistinctPositionsAndMultipleDnfsWithPoleAndFastLap(boolean bonusOnDnf) {
        List<ResultDTO> batch = java.util.stream.LongStream.rangeClosed(1, 8)
                .mapToObj(ResultBatchValidationTest::result).toList();
        for (int i = 0; i < 6; i++)
            batch.get(i).setPosition(new PositionDTO((long) i + 10, i + 1, 25 - i));
        // Position numbers and points are resolved from the stored rows.
        batch.get(bonusOnDnf ? 6 : 0).setFastlap(1);
        batch.get(bonusOnDnf ? 7 : 0).setPole(1);
        List<Result> mapped = batch.stream()
                .map(dto -> new Result()).toList();
        when(resultMapper.convertResultsDTOToResults(batch)).thenReturn(mapped);

        assertEquals(200, resultService.saveResults(batch).getStatusCode().value());
        verify(results).saveAllAndFlush(mapped);
    }

    @Test
    void fullSprintBatchAcceptsDistinctPositionsAndMultipleDnfs() {
        List<SprintDTO> batch = java.util.stream.LongStream.rangeClosed(1, 8)
                .mapToObj(id -> new SprintDTO(null, result(id).getRace(), result(id).getDriver(),
                        id <= 6 ? new SprintPositionDTO(id + 10, (int) id, 9 - (int) id) : null)).toList();
        List<Sprint> mapped = batch.stream()
                .map(dto -> new Sprint()).toList();
        when(sprintMapper.convertSprintsDTOToSprints(batch)).thenReturn(mapped);

        assertEquals(200, sprintService.saveSprints(batch, "version").getStatusCode().value());
        verify(sprints).saveAllAndFlush(mapped);
    }

    @ParameterizedTest
    @MethodSource("invalidEntries")
    void invalidSecondResultDoesNotReadDeleteOrSave(Consumer<ResultDTO> invalidate) {
        ResultDTO invalid = result(2L);
        invalidate.accept(invalid);
        assertEquals(400, resultService.saveResults(List.of(result(1L), invalid)).getStatusCode().value());
        verifyNoInteractions(results, resultMapper);
    }

    @ParameterizedTest
    @MethodSource("invalidEntries")
    void invalidSecondSprintDoesNotReadDeleteOrSave(Consumer<ResultDTO> invalidate) {
        ResultDTO invalid = result(2L);
        invalidate.accept(invalid);
        SprintDTO valid = new SprintDTO(null, result(1L).getRace(), result(1L).getDriver(), null);
        SprintDTO invalidSprint = new SprintDTO(null, invalid.getRace(), invalid.getDriver(),
                invalid.getPosition() == null ? null : new SprintPositionDTO());
        assertEquals(400, sprintService.saveSprints(List.of(valid, invalidSprint), "version").getStatusCode().value());
        verifyNoInteractions(sprints, sprintMapper);
    }

    @Test
    void nullEmptyAndNullElementsAreBadRequestsWithoutPersistence() {
        for (List<ResultDTO> batch : Arrays.asList(null, List.<ResultDTO>of(), Arrays.asList(result(1L), null))) {
            assertEquals(400, resultService.saveResults(batch).getStatusCode().value());
        }
        for (List<SprintDTO> batch : Arrays.asList(null, List.<SprintDTO>of(), Arrays.<SprintDTO>asList((SprintDTO) null))) {
            assertEquals(400, sprintService.saveSprints(batch, "version").getStatusCode().value());
        }
        verifyNoInteractions(results, sprints, resultMapper, sprintMapper);
    }

}
