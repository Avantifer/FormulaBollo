package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Race;
import formula.bollo.entity.Season;
import formula.bollo.mapper.RaceMapper;
import formula.bollo.mapper.SeasonMapper;
import formula.bollo.model.RaceDTO;
import formula.bollo.model.SeasonDTO;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.SeasonRepository;

@ExtendWith(MockitoExtension.class)
class RaceServiceTest {

    @InjectMocks
    private RaceService raceService;

    @Mock
    private SeasonRepository seasonRepository;

    @Mock
    private RaceRepository raceRepository;

    @Mock
    private SeasonMapper seasonMapper;

    @Mock
    private RaceMapper raceMapper;

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void saveCannotChangeFinished(int finished) {
        Season season = new Season(1L, "Season", 1, 2026);
        Race stored = new Race(1L, "GP", "", "", LocalDateTime.now(), season, finished);
        RaceDTO input = new RaceDTO(1L, "GP", "", "", stored.getDateStart(),
                new SeasonDTO(1L, "Season", 1, "2026"), 1 - finished);
        when(seasonRepository.findByNumber(1)).thenReturn(season);
        when(raceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stored));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(input));

        assertEquals(400, error.getStatusCode().value());
        assertEquals(finished, stored.getFinished());
        verify(raceRepository, org.mockito.Mockito.never()).saveAndFlush(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void updateCannotChangeSeason() {
        Season storedSeason = new Season(1L, "Season", 1, 2026);
        Season otherSeason = new Season(2L, "Other season", 2, 2027);
        Race stored = new Race(1L, "GP", "", "", LocalDateTime.of(2026, 5, 1, 12, 0), storedSeason, 0);
        RaceDTO input = new RaceDTO(1L, "Changed GP", "", "", stored.getDateStart(),
                new SeasonDTO(2L, "Other season", 2, "2027"), 0);
        when(seasonRepository.findByNumber(2)).thenReturn(otherSeason);
        when(raceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stored));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(input));

        assertEquals(409, error.getStatusCode().value());
        assertSame(storedSeason, stored.getSeason());
        assertEquals("GP", stored.getName());
        verify(raceRepository, org.mockito.Mockito.never()).saveAndFlush(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void finishedRaceCannotChangeDate() {
        Season season = new Season(1L, "Season", 1, 2026);
        LocalDateTime date = LocalDateTime.of(2026, 5, 1, 12, 0);
        Race stored = new Race(1L, "GP", "", "", date, season, 1);
        RaceDTO input = new RaceDTO(1L, "Changed GP", "", "", date.plusHours(2),
                new SeasonDTO(1L, "Season", 1, "2026"), 1);
        when(seasonRepository.findByNumber(1)).thenReturn(season);
        when(raceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stored));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(input));

        assertEquals(409, error.getStatusCode().value());
        assertTrue(error.getReason().contains("reabrir"));
        assertEquals(date, stored.getDateStart());
        assertEquals("GP", stored.getName());
        verify(raceRepository, org.mockito.Mockito.never()).saveAndFlush(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void finishedRaceCanKeepTheSameDate() {
        Season season = new Season(1L, "Season", 1, 2026);
        Race stored = new Race(1L, "GP", "", "", LocalDateTime.of(2026, 5, 1, 12, 0), season, 1);
        RaceDTO input = new RaceDTO(1L, "Changed GP", "", "", LocalDateTime.of(2026, 5, 1, 12, 0),
                new SeasonDTO(1L, "Season", 1, "2026"), 1);
        when(seasonRepository.findByNumber(1)).thenReturn(new Season(1L, "Season", 1, 2026));
        when(raceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stored));

        assertEquals(200, raceService.saveRace(input).getStatusCode().value());
        assertEquals("Changed GP", stored.getName());
        assertEquals(input.getDateStart(), stored.getDateStart());
        verify(raceRepository).saveAndFlush(stored);
    }

    @Test
    void pendingRaceCanChangeDate() {
        Season season = new Season(1L, "Season", 1, 2026);
        Race stored = new Race(1L, "GP", "", "", LocalDateTime.of(2026, 5, 1, 12, 0), season, 0);
        RaceDTO input = new RaceDTO(1L, "GP", "", "", stored.getDateStart().plusHours(2),
                new SeasonDTO(1L, "Season", 1, "2026"), 0);
        when(seasonRepository.findByNumber(1)).thenReturn(season);
        when(raceRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(stored));

        assertEquals(200, raceService.saveRace(input).getStatusCode().value());
        assertEquals(input.getDateStart(), stored.getDateStart());
        verify(raceRepository).saveAndFlush(stored);
    }

    @Test
    void newRaceStartsPendingEvenWhenClientSendsFinished() {
        Season season = new Season(1L, "Season", 1, 2026);
        RaceDTO input = new RaceDTO(null, "GP", "", "", LocalDateTime.now(),
                new SeasonDTO(1L, "Season", 1, "2026"), 1);
        Race mapped = new Race(null, "GP", "", "", input.getDateStart(), season, 1);
        when(seasonRepository.findByNumber(1)).thenReturn(season);
        when(raceMapper.raceDTOToRace(input)).thenReturn(mapped);

        assertEquals(200, raceService.saveRace(input).getStatusCode().value());
        assertEquals(0, mapped.getFinished());
        verify(raceRepository).saveAndFlush(mapped);
    }

    @Test
    void saveRaceSeasonEmpty() {
        SeasonDTO seasonDTO = new SeasonDTO(1L, "Temporada 1", 1, "2023");
        RaceDTO raceDTO = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(raceDTO));

        assertEquals(400, error.getStatusCode().value());
        assertEquals("No existe la temporada 1", error.getReason());
        verifyNoInteractions(raceRepository, raceMapper, seasonMapper);
    }

    @Test
    void saveRaceUpdatesByIdUsingStoredSeason() {
        SeasonDTO seasonDTO = new SeasonDTO(1L, "Nombre manipulado", 1, "2099");
        RaceDTO raceDTO = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);

        Season season = new Season(1L, "Temporada 1", 1, 2023);
        Race race = new Race(1L, "Francia", "", "", LocalDateTime.now(), season, 0);

        when(seasonRepository.findByNumber(anyInt())).thenReturn(season);
        when(raceRepository.findByIdForUpdate(raceDTO.getId())).thenReturn(Optional.of(race));

        ResponseEntity<String> responseEntity = raceService.saveRace(raceDTO);

        assertEquals("La carrera se ha actualizado correctamente", responseEntity.getBody());
        assertSame(season, race.getSeason());
        assertEquals("Temporada 1", race.getSeason().getName());
        assertEquals(2023, race.getSeason().getYear());
        verify(raceRepository).saveAndFlush(race);
        verify(raceRepository).findByIdForUpdate(raceDTO.getId());
        verifyNoInteractions(seasonMapper);
    }

    @Test
    void saveRace() {
        SeasonDTO seasonDTO = new SeasonDTO(1L, "Temporada 1", 1, "2023");
        RaceDTO raceDTO = new RaceDTO(null, "Francia", "", "", LocalDateTime.now(), seasonDTO, 0);

        Season season = new Season(1L, "Temporada 1", 1, 2023);

        when(seasonRepository.findByNumber(anyInt())).thenReturn(season);
        Race mappedRace = new Race();
        when(raceMapper.raceDTOToRace(raceDTO)).thenReturn(mappedRace);

        ResponseEntity<String> responseEntity = raceService.saveRace(raceDTO);

        assertEquals("La carrera se ha creado correctamente", responseEntity.getBody());
        assertSame(season, mappedRace.getSeason());
        verify(raceRepository).saveAndFlush(mappedRace);
    }

    @Test
    void missingSeasonReturnsBadRequestWithoutSaving() {
        RaceDTO input = new RaceDTO(1L, "Francia", "", "", LocalDateTime.now(), null, 0);

        ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(input));

        assertEquals(400, error.getStatusCode().value());
        verifyNoInteractions(seasonRepository, raceRepository, raceMapper, seasonMapper);
    }

    @Test
    void missingOrBlankNameReturnsBadRequestWithoutSaving() {
        RaceDTO input = new RaceDTO(1L, null, "", "", LocalDateTime.now(),
                new SeasonDTO(1L, "Temporada 1", 1, "2023"), 0);
        for (String name : new String[] {null, "", "   "}) {
            input.setName(name);
            ResponseStatusException error = assertThrows(ResponseStatusException.class, () -> raceService.saveRace(input));
            assertEquals(400, error.getStatusCode().value());
        }
        verifyNoInteractions(seasonRepository, raceRepository, raceMapper, seasonMapper);
    }

}
