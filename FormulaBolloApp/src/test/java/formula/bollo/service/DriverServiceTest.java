package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Position;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.entity.Season;
import formula.bollo.entity.Team;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.DriverInfoDTO;
import formula.bollo.repository.ChampionshipRepository;
import formula.bollo.repository.PenaltyRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;

@ExtendWith(MockitoExtension.class)
class DriverServiceTest {

    @InjectMocks
    private DriverService driverService;

    @Mock
    private DriverMapper driverMapper;

    @Mock
    private ResultMapper resultMapper;

    @Mock
    private ResultRepository resultRepository;

    @Mock
    private ChampionshipRepository championshipRepository;

    @Mock
    private PenaltyRepository penaltyRepository;

    @Mock
    private SprintRepository sprintRepository;

    @Mock
    private ResultService resultService;

    @Test
    void getAllInfoDriverEmpty() {
        DriverInfoDTO driverInfoDTO = this.driverService.getAllInfoDriver(Arrays.asList());

        assertNull(driverInfoDTO);
    }

    @Test
    void driverProfileComputesItsStats() {
        Season season = new Season(2L, "Temporada 2", 2, 2024);
        Team team = new Team(1L, "Haas", "", "", season);
        Driver driver = new Driver(1L, "Avantifer", 2, "", season, team);

        Race older = new Race();
        older.setId(1L);
        older.setDateStart(LocalDateTime.of(2024, 1, 1, 0, 0));
        Race newer = new Race();
        newer.setId(2L);
        newer.setDateStart(LocalDateTime.of(2024, 2, 1, 0, 0));

        Result win = new Result(1L, older, driver, new Position(1L, 1, 25), 1, 1);
        Result fourth = new Result(2L, newer, driver, new Position(4L, 4, 12), 0, 0);
        Result dnf = new Result(3L, newer, driver, null, 0, 0);

        when(resultRepository.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(List.of(win, fourth, dnf));
        when(sprintRepository.findByDriverIds(anyList())).thenReturn(List.of());
        when(penaltyRepository.findByDriverIds(anyList())).thenReturn(2);
        when(championshipRepository.findByDriverIds(anyList())).thenReturn(1);
        when(resultService.sumPoints(anyList(), anyList())).thenReturn(38);
        when(resultMapper.convertResultsToResultsDTO(anyList())).thenReturn(List.of());

        DriverInfoDTO info = this.driverService.getAllInfoDriver(List.of(driver));

        assertEquals(1, info.getPoles());
        assertEquals(1, info.getFastlaps());
        assertEquals(2, info.getRacesFinished());
        assertEquals(1, info.getPodiums());
        assertEquals(1, info.getVictories());
        assertEquals(1, info.getBestPosition());
        assertEquals(2.5, info.getAveragePosition());
        assertEquals(2, info.getPenalties());
        assertEquals(1, info.getChampionships());
        assertEquals(38, info.getTotalPoints());

        // Las 5 últimas carreras terminadas, de la más reciente a la más antigua.
        ArgumentCaptor<List<Result>> last5 = ArgumentCaptor.captor();
        verify(resultMapper).convertResultsToResultsDTO(last5.capture());
        assertEquals(List.of(fourth, win), last5.getValue());
    }

    @Test
    void overviewCountersSumEveryRecordOfAName() {
        Team team = new Team(1L, "Haas", "", "", null);
        Driver older = new Driver(1L, "Ana", 1, "", new Season(1L, "T1", 1, 2023), team);
        Driver latest = new Driver(2L, "Ana", 1, "", new Season(2L, "T2", 2, 2024), team);
        Race race = new Race();
        race.setId(1L);
        race.setFinished(1);
        Result win = new Result(1L, race, older, new Position(1L, 1, 25), 1, 1);
        Result fourth = new Result(2L, race, latest, new Position(4L, 4, 12), 0, 0);
        Result dnf = new Result(3L, race, latest, null, 1, 0);
        when(resultService.sumPoints(anyList(), anyList())).thenReturn(38);
        when(driverMapper.driverToDriverDTO(latest)).thenReturn(new DriverDTO(2L, "Ana", 1, "", null, null));

        List<Driver> records = List.of(older, latest);
        List<formula.bollo.entity.Penalty> penalties = java.util.stream.Stream.of(older, older, latest, latest, latest)
                .map(driver -> new formula.bollo.entity.Penalty(null, race, driver, "", null, null)).toList();
        DriverInfoDTO info = driverService.counters(records,
                DriverService.Rows.from(List.of(win, fourth, dnf), List.of(), penalties));

        assertEquals(2L, info.getDriver().getId());
        assertEquals(1, info.getPoles());
        assertEquals(2, info.getFastlaps());
        assertEquals(2, info.getRacesFinished());
        assertEquals(1, info.getVictories());
        assertEquals(1, info.getPodiums());
        assertEquals(2.5, info.getAveragePosition());
        assertEquals(5, info.getPenalties());
        assertEquals(38, info.getTotalPoints());
        assertNull(info.getLast5Results());
        verifyNoInteractions(championshipRepository, resultMapper);
    }
}
