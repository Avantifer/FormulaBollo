package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.*;
import formula.bollo.repository.*;
import formula.bollo.utils.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.server.ResponseStatusException;

@Isolated
class PersistenceConflictLoggingTest {
    private static final long RACE_ID = 7341L;
    private static final String USERNAME = "private-user";
    private static final String EMAIL = "private@example.test";
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private Logger logger;
    private Level previousLevel;
    private boolean previousAdditivity;
    private final RaceRepository races = mock(RaceRepository.class);
    private final Season season = new Season(2L, "Season", Constants.ACTUAL_SEASON, 2026);
    private final Race race = new Race(RACE_ID, "GP", "", "",
            LocalDateTime.of(2099, 6, 2, 18, 0), season, 0);
    private final Team team = new Team(1L, "Team", "", "", season);
    private final Driver driver = new Driver(1L, "Driver", 1, "", season, team);
    private final SeasonDTO seasonDTO = new SeasonDTO(2L, "Season", Constants.ACTUAL_SEASON, "2026");
    private final RaceDTO raceDTO = new RaceDTO(RACE_ID, "GP", "", "", race.getDateStart(), seasonDTO, 0);
    private final DriverDTO driverDTO = new DriverDTO(1L, "Driver", 1, "", seasonDTO, null);

    @BeforeEach
    void captureWithoutFileAppenders() {
        logger = (Logger) LoggerFactory.getLogger("formula.bollo");
        previousLevel = logger.getLevel();
        previousAdditivity = logger.isAdditive();
        logger.setLevel(Level.INFO);
        logger.setAdditive(false);
        events.setContext(logger.getLoggerContext());
        events.start();
        logger.addAppender(events);
        when(races.findById(RACE_ID)).thenReturn(Optional.of(race));
        when(races.findWithSeasonById((int) RACE_ID)).thenReturn(Optional.of(race));
    }

    @AfterEach
    void restoreLogging() {
        logger.detachAppender(events);
        logger.setLevel(previousLevel);
        logger.setAdditive(previousAdditivity);
        events.stop();
    }

    @ParameterizedTest
    @CsvSource({"race,false", "race,true", "election,false", "election,true",
            "points,false", "points,true", "adminPrices,false", "adminPrices,true",
            "calculatedPrices,false", "calculatedPrices,true", "results,false", "results,true",
            "sprints,false", "sprints,true"})
    void persistenceConflictRetainsCauseAndWarnsWithRaceId(String site, boolean concurrency) {
        RuntimeException failure = concurrency ? new ConcurrencyFailureException("deadlock")
                : new DataIntegrityViolationException("NOT NULL constraint violation");
        Executable save = switch (site) {
            case "race" -> raceSave(failure);
            case "election" -> electionSave(failure);
            case "points" -> pointsSave(failure);
            case "adminPrices" -> priceSave(failure, false);
            case "calculatedPrices" -> priceSave(failure, true);
            case "results" -> resultsSave(failure);
            case "sprints" -> sprintsSave(failure);
            default -> throw new IllegalArgumentException(site);
        };

        ResponseStatusException error = assertThrows(ResponseStatusException.class, save);

        String reason = switch (site) {
            case "race" -> "Ya existe una carrera con ese nombre en la temporada o hay otro guardado simultáneo";
            case "election" -> "Tu equipo ya se estaba guardando. Vuelve a intentarlo";
            case "points" -> "Otro guardado simultáneo ha modificado los puntos. Vuelve a intentarlo";
            case "adminPrices", "calculatedPrices" -> "Otro guardado simultáneo ha modificado los precios. Vuelve a intentarlo";
            default -> "Otro guardado simultáneo ha modificado esta carrera. Vuelve a intentarlo";
        };
        List<ILoggingEvent> warnings = events.list.stream().filter(e -> e.getLevel() == Level.WARN).toList();
        assertAll(
                () -> assertEquals(409, error.getStatusCode().value()),
                () -> assertEquals(reason, error.getReason()),
                () -> assertSame(failure, error.getCause()),
                () -> {
                    assertEquals(1, warnings.size());
                    ILoggingEvent warning = warnings.getFirst();
                    assertTrue(warning.getFormattedMessage().contains(String.valueOf(RACE_ID)));
                    assertInstanceOf(ThrowableProxy.class, warning.getThrowableProxy());
                    assertSame(failure, ((ThrowableProxy) warning.getThrowableProxy()).getThrowable());
                    assertEquals(1, warning.getArgumentArray().length);
                    assertEquals(RACE_ID, ((Number) warning.getArgumentArray()[0]).longValue());
                    assertFalse(warning.getFormattedMessage().contains(USERNAME));
                    assertFalse(warning.getFormattedMessage().contains(EMAIL));
                });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void raceNameOf51CharactersIsBadRequestBeforeAnyWrite(boolean update) {
        SeasonRepository seasons = mock(SeasonRepository.class);
        RaceMapper mapper = mock(RaceMapper.class);
        when(seasons.findByNumber(Constants.ACTUAL_SEASON)).thenReturn(season);
        when(mapper.raceDTOToRace(raceDTO)).thenReturn(race);
        when(races.findByIdForUpdate(RACE_ID)).thenReturn(Optional.of(race));
        when(races.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("value too long"));
        RaceService service = new RaceService(seasons, races, mock(SeasonMapper.class), mapper);
        raceDTO.setId(update ? RACE_ID : null);
        raceDTO.setName("x".repeat(51));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> service.saveRace(raceDTO));

        assertAll(
                () -> assertEquals(400, error.getStatusCode().value()),
                () -> assertEquals("El nombre de la carrera no puede superar los 50 caracteres", error.getReason()),
                () -> verify(races, never()).saveAndFlush(any()),
                () -> assertEquals("GP", race.getName()));
    }

    private Executable raceSave(RuntimeException failure) {
        SeasonRepository seasons = mock(SeasonRepository.class);
        when(seasons.findByNumber(Constants.ACTUAL_SEASON)).thenReturn(season);
        when(races.findByIdForUpdate(RACE_ID)).thenReturn(Optional.of(race));
        when(races.saveAndFlush(any())).thenThrow(failure);
        RaceService service = new RaceService(seasons, races, mock(SeasonMapper.class), mock(RaceMapper.class));
        return () -> service.saveRace(raceDTO);
    }

    private Executable electionSave(RuntimeException failure) {
        AccountRepository accounts = mock(AccountRepository.class);
        when(accounts.findByUsername(USERNAME)).thenReturn(List.of(
                new Account(7L, USERNAME, "hash", 0, EMAIL, true, null, 0, 0)));
        FantasyElectionRepository elections = mock(FantasyElectionRepository.class);
        FantasyElectionMapper mapper = mock(FantasyElectionMapper.class);
        when(mapper.fantasyElectionDTOToFantasyElection(any())).thenReturn(new FantasyElection());
        when(elections.saveAndFlush(any())).thenThrow(failure);
        FantasyPriceDriverRepository driverPrices = mock(FantasyPriceDriverRepository.class);
        FantasyPriceTeamRepository teamPrices = mock(FantasyPriceTeamRepository.class);
        FantasyElectionDTO input = new FantasyElectionDTO();
        input.setRace(raceDTO);
        List<DriverDTO> drivers = java.util.stream.LongStream.rangeClosed(1, 3).mapToObj(id -> {
            DriverDTO dto = new DriverDTO();
            dto.setId(id);
            return dto;
        }).toList();
        input.setDriverOne(drivers.get(0));
        input.setDriverTwo(drivers.get(1));
        input.setDriverThree(drivers.get(2));
        TeamDTO first = new TeamDTO();
        first.setId(1L);
        TeamDTO second = new TeamDTO();
        second.setId(2L);
        input.setTeamOne(first);
        input.setTeamTwo(second);
        when(driverPrices.findByRaceId((int) RACE_ID)).thenReturn(drivers.stream().map(dto -> {
            Driver d = new Driver();
            d.setId(dto.getId());
            return new FantasyPriceDriver(null, d, race, 1_000_000);
        }).toList());
        when(teamPrices.findByRaceId((int) RACE_ID)).thenReturn(List.of(
                new FantasyPriceTeam(null, team, race, 1_000_000),
                new FantasyPriceTeam(null, new Team(2L, "Other", "", "", season), race, 1_000_000)));
        FantasyElectionService service = new FantasyElectionService(accounts, races, elections, driverPrices,
                teamPrices, mapper, mock(AccountMapper.class),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), true);
        return () -> service.saveFantasyElection(input, USERNAME);
    }

    private Executable pointsSave(RuntimeException failure) {
        ResultRepository results = mock(ResultRepository.class);
        when(results.findByRaceId((int) RACE_ID)).thenReturn(List.of(new Result(null, race, driver, null, 0, 0)));
        FantasyPointsDriverRepository points = mock(FantasyPointsDriverRepository.class);
        when(points.saveAllAndFlush(anyList())).thenThrow(failure);
        FantasyPointsService service = new FantasyPointsService(results, points,
                mock(FantasyPointsTeamRepository.class), mock(FantasyPriceService.class), mock(RaceService.class));
        return () -> service.saveDriverTeamPoints((int) RACE_ID);
    }

    private Executable priceSave(RuntimeException failure, boolean calculated) {
        FantasyPriceDriverRepository prices = mock(FantasyPriceDriverRepository.class);
        FantasyPriceTeamRepository teamPrices = mock(FantasyPriceTeamRepository.class);
        when(prices.saveAllAndFlush(anyList())).thenThrow(failure);
        when(prices.findSeasonDrivers(Constants.ACTUAL_SEASON)).thenReturn(List.of(driver));
        FantasyPriceService service = spy(new FantasyPriceService(races, mock(ResultRepository.class), prices,
                teamPrices, mock(FantasyPointsDriverRepository.class), mock(FantasyPointsTeamRepository.class),
                mock(FantasyPriceMapper.class), mock(FantasyPointsMapper.class), new RaceService(mock(SeasonRepository.class), races,
                        mock(SeasonMapper.class), mock(RaceMapper.class))));
        if (!calculated) {
            return () -> service.saveAdminPrices((int) RACE_ID, new AdminPricesDTO.Update(
                    List.of(new AdminPricesDTO.Price(1L, BigDecimal.valueOf(1_000_000))), List.of()));
        }
        Race next = new Race(RACE_ID + 1, "Next", "", "", race.getDateStart().plusDays(7), season, 0);
        when(races.findBySeason(Constants.ACTUAL_SEASON)).thenReturn(List.of(race, next));
        doReturn(List.of(new FantasyPriceDriver(null, driver, next, 1_000_000)))
                .when(service).createDriversPrices(anyList(), eq(next), anyMap());
        doReturn(List.of()).when(service).createTeamsPrices(anyList(), eq(next));
        return () -> service.saveDriverTeamPrices((int) RACE_ID);
    }

    private Executable resultsSave(RuntimeException failure) {
        ResultRepository results = mock(ResultRepository.class);
        when(results.saveAllAndFlush(anyList())).thenThrow(failure);
        ResultMapper mapper = mock(ResultMapper.class);
        when(mapper.convertResultsDTOToResults(anyList())).thenReturn(List.of(new Result()));
        DriverRepository drivers = mock(DriverRepository.class);
        when(drivers.findById(1L)).thenReturn(Optional.of(driver));
        ResultService service = new ResultService(results, mock(SprintRepository.class), mapper,
                mock(DriverMapper.class), races, drivers, mock(PositionRepository.class));
        return () -> service.saveResults(List.of(new ResultDTO(null, raceDTO, driverDTO, null, 0, 0)));
    }

    private Executable sprintsSave(RuntimeException failure) {
        SprintRepository sprints = mock(SprintRepository.class);
        when(sprints.saveAllAndFlush(anyList())).thenThrow(failure);
        SprintMapper mapper = mock(SprintMapper.class);
        when(mapper.convertSprintsDTOToSprints(anyList())).thenReturn(List.of(new Sprint()));
        DriverRepository drivers = mock(DriverRepository.class);
        when(drivers.findAllById(any())).thenReturn(List.of(driver));
        SprintService service = new SprintService(sprints, mapper, mock(ResultsVersionService.class), races,
                drivers, mock(SprintPositionRepository.class));
        return () -> service.saveSprints(List.of(new SprintDTO(null, raceDTO, driverDTO, null)), "version");
    }
}
