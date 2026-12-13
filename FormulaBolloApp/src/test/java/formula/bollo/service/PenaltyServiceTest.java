package formula.bollo.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Penalty;
import formula.bollo.entity.PenaltySeverity;
import formula.bollo.entity.Race;
import formula.bollo.entity.Season;
import formula.bollo.entity.Team;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.PenaltyMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.PenaltyDTO;
import formula.bollo.model.PenaltySeverityDTO;
import formula.bollo.model.RaceDTO;
import formula.bollo.model.SeasonDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.PenaltyRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.PenaltySeverityRepository;

@ExtendWith(MockitoExtension.class)
class PenaltyServiceTest {

    @Mock
    private DriverRepository driverRepository;

    @Mock
    private PenaltySeverityRepository penaltySeverityRepository;

    @BeforeEach
    void serverReferences() {
        lenient().when(raceRepository.findByIdForUpdate(1)).thenReturn(Optional.of(penalty().getRace()));
        lenient().when(driverRepository.findById(1L)).thenReturn(Optional.of(penalty().getDriver()));
        lenient().when(penaltySeverityRepository.existsById(1L)).thenReturn(true);
    }

    @InjectMocks
    private PenaltyService penaltyService;

    @Mock
    private PenaltyRepository penaltyRepository;

    @Mock
    private RaceRepository raceRepository;

    @Mock
    private PenaltyMapper penaltyMapper;

    @Mock
    private DriverMapper driverMapper;

    @Test
    void mismatchedSeasonIsRejectedBeforeReplacingPenalties() {
        PenaltyDTO input = penaltyDTO();
        Penalty mapped = penalty();
        mapped.setSeason(new Season(9L, "Other", 9, 2026));
        input.getSeason().setId(9L);
        when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(mapped);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> penaltyService.savePenalties(List.of(input), 1, 1, 1));

        assertEquals(400, error.getStatusCode().value());
        verifyNoInteractions(penaltyRepository);
    }

    @Test
    void replacementUsesServerSeasonNumberDespiteClientNumber() {
        PenaltyDTO input = penaltyDTO();
        Penalty mapped = penalty();
        input.getSeason().setNumber(999);
        mapped.getSeason().setNumber(999);
        when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(mapped);

        penaltyService.savePenalties(List.of(input), 1, 1, 1);

        verify(penaltyRepository).findByDriverAndRaceAndSeverity(1, 1, 1, 2);
        assertEquals(2, mapped.getSeason().getNumber());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void anotherSeasonDriverCannotReplaceOrClearPenalties(boolean empty) {
        Driver driver = penalty().getDriver();
        driver.setSeason(new Season(9L, "Other", 9, 2026));
        when(driverRepository.findById(1L)).thenReturn(Optional.of(driver));
        PenaltyDTO input = penaltyDTO();
        if (!empty) when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(penalty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> penaltyService.savePenalties(empty ? List.of() : List.of(input), 1, 1, 1));

        assertEquals(400, error.getStatusCode().value());
        var reads = inOrder(raceRepository, driverRepository);
        reads.verify(raceRepository).findByIdForUpdate(1);
        reads.verify(driverRepository).findById(1L);
        verifyNoInteractions(penaltyRepository);
    }

    @Test
    void savePenaltiesNoReason() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);
        RaceDTO raceDTO = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);
        PenaltySeverityDTO penaltySeverityDTO = new PenaltySeverityDTO(1L, "Leve");
        PenaltyDTO penaltyDTO = new PenaltyDTO(1L, raceDTO, driverDTO, "Razon", penaltySeverityDTO, seasonDTO);

        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);
        PenaltySeverity penaltySeverity = new PenaltySeverity(1L, "Leve");
        Penalty penalty = new Penalty(1L, race, driver, "", penaltySeverity, season);

        when(penaltyMapper.penaltyDTOToPenalty(any())).thenReturn(penalty);
        penaltyService.savePenalties(Arrays.asList(penaltyDTO), 1, 1, 1);

        verify(penaltyRepository, times(0)).save(any());
    }

    @Test
    void savePenalties() {
        SeasonDTO seasonDTO = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO teamDTO = new TeamDTO(1L, "Haas", "", "", seasonDTO);
        DriverDTO driverDTO = new DriverDTO(1L, "Avantifer", 2, "", seasonDTO, teamDTO);
        RaceDTO raceDTO = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);
        PenaltySeverityDTO penaltySeverityDTO = new PenaltySeverityDTO(1L, "Leve");
        PenaltyDTO penaltyDTO = new PenaltyDTO(1L, raceDTO, driverDTO, "Razon", penaltySeverityDTO, seasonDTO);

        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);
        PenaltySeverity penaltySeverity = new PenaltySeverity(1L, "Leve");
        Penalty penalty = new Penalty(1L, race, driver, "Razon", penaltySeverity, season);

        when(penaltyMapper.penaltyDTOToPenalty(any())).thenReturn(penalty);
        penaltyService.savePenalties(Arrays.asList(penaltyDTO), 1, 1, 1);

        verify(penaltyRepository, times(1)).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"reason", "race", "driver", "severity", "season"})
    void invalidSecondPenaltyDoesNotDeleteOrSaveAnything(String missing) {
        PenaltyDTO valid = penaltyDTO();
        PenaltyDTO invalid = penaltyDTO();
        switch (missing) {
            case "reason" -> invalid.setReason(null);
            case "race" -> invalid.setRace(null);
            case "driver" -> invalid.setDriver(null);
            case "severity" -> invalid.setPenaltySeverity(null);
            case "season" -> invalid.setSeason(null);
        }
        when(penaltyMapper.penaltyDTOToPenalty(valid)).thenReturn(penalty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> penaltyService.savePenalties(List.of(valid, invalid), 1, 1, 1));

        assertEquals(400, error.getStatusCode().value());
        verifyNoInteractions(penaltyRepository);
    }

    @Test
    void replacementDeletesAndSavesInServiceAfterValidation() throws Exception {
        PenaltyDTO input = penaltyDTO();
        input.setId(13L);
        Penalty saved = penalty();
        saved.setId(13L);
        Penalty previous = penalty();
        when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(saved);
        when(penaltyRepository.findByDriverAndRaceAndSeverity(1, 1, 1, 2)).thenReturn(List.of(previous));

        penaltyService.savePenalties(List.of(input), 1, 1, 1);

        var order = inOrder(raceRepository, driverRepository, penaltyRepository);
        order.verify(raceRepository).findByIdForUpdate(1);
        order.verify(driverRepository).findById(1L);
        order.verify(penaltyRepository).findByDriverAndRaceAndSeverity(1, 1, 1, 2);
        order.verify(penaltyRepository).deleteAll(List.of(previous));
        order.verify(penaltyRepository).save(saved);
        ArgumentCaptor<Penalty> inserted = ArgumentCaptor.forClass(Penalty.class);
        verify(penaltyRepository).save(inserted.capture());
        assertNull(inserted.getValue().getId());
        assertNotNull(PenaltyService.class.getMethod("savePenalties", List.class, int.class, int.class, int.class)
                .getAnnotation(Transactional.class));
    }

    @Test
    void emptyReplacementClearsRequestedDriverRaceAndSeverity() {
        Penalty previous = penalty();
        when(penaltyRepository.findByDriverAndRaceAndSeverity(1, 1, 1, 2)).thenReturn(List.of(previous));

        penaltyService.savePenalties(List.of(), 1, 1, 1);

        var order = inOrder(raceRepository, driverRepository, penaltyRepository);
        order.verify(raceRepository).findByIdForUpdate(1);
        order.verify(driverRepository).findById(1L);
        order.verify(penaltyRepository).findByDriverAndRaceAndSeverity(1, 1, 1, 2);
        order.verify(penaltyRepository).deleteAll(List.of(previous));
        verifyNoMoreInteractions(penaltyRepository);
    }

    @Test
    void mismatchedRequestScopeDoesNotDeleteAnything() {
        PenaltyDTO input = penaltyDTO();
        when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(penalty());

        assertThrows(ResponseStatusException.class,
                () -> penaltyService.savePenalties(List.of(input), 9, 1, 1));

        verifyNoInteractions(penaltyRepository);
    }

    @Test
    void mismatchedRequestSeverityDoesNotTouchRepository() {
        PenaltyDTO input = penaltyDTO();
        when(penaltyMapper.penaltyDTOToPenalty(input)).thenReturn(penalty());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> penaltyService.savePenalties(List.of(input), 1, 1, 2));

        assertEquals(400, error.getStatusCode().value());
        verifyNoInteractions(penaltyRepository);
    }

    private PenaltyDTO penaltyDTO() {
        SeasonDTO season = new SeasonDTO(2L, "Temporada 3", 2, "2025");
        TeamDTO team = new TeamDTO(1L, "Haas", "", "", season);
        return new PenaltyDTO(0L,
                new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), season, 0),
                new DriverDTO(1L, "Avantifer", 2, "", season, team),
                "Razon", new PenaltySeverityDTO(1L, "Leve"), season);
    }

    private Penalty penalty() {
        Season season = new Season(2L, "Temporada 3", 2, 2025);
        Team team = new Team(1L, "Haas", "", "", season);
        return new Penalty(0L,
                new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0),
                new Driver(1L, "Avantifer", 2, "", season, team),
                "Razon", new PenaltySeverity(1L, "Leve"), season);
    }
}
