package formula.bollo.service;

import java.util.Comparator;
import java.util.Objects;

import org.springframework.cache.annotation.CacheEvict;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Race;
import formula.bollo.entity.Season;
import formula.bollo.mapper.RaceMapper;
import formula.bollo.mapper.SeasonMapper;
import formula.bollo.model.RaceDTO;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.SeasonRepository;
import formula.bollo.utils.Constants;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class RaceService {

    public static final Comparator<Race> CALENDAR_ORDER = Comparator.comparing(Race::getDateStart)
            .thenComparing(Race::getId);

    private SeasonRepository seasonRepository;
    private RaceRepository raceRepository;

    private SeasonMapper seasonMapper;
    private RaceMapper raceMapper;

    public RaceService(SeasonRepository seasonRepository, RaceRepository raceRepository, SeasonMapper seasonMapper,
            RaceMapper raceMapper) {
        this.seasonRepository = seasonRepository;
        this.raceRepository = raceRepository;
        this.seasonMapper = seasonMapper;
        this.raceMapper = raceMapper;
    }

    public Race requireCurrentSeasonRace(int raceId) {
        Race race = raceRepository.findWithSeasonById(raceId).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No se ha encontrado la carrera"));
        if (race.getSeason().getNumber() != Constants.ACTUAL_SEASON)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Solo se pueden modificar carreras de la temporada actual");
        return race;
    }

    /**
     * Saves or updates a race based on the provided RaceDTO.
     *
     * @param raceDTO The RaceDTO containing race information to be saved or
     *                updated.
     */
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveRace(RaceDTO raceDTO) {
        if (raceDTO.getSeason() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La temporada es obligatoria");
        }
        if (raceDTO.getName() == null || raceDTO.getName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El nombre de la carrera es obligatorio");
        }
        if (raceDTO.getName().length() > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El nombre de la carrera no puede superar los 50 caracteres");
        }
        if (raceDTO.getDateStart() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha de inicio es obligatoria");
        }
        if (raceDTO.getFlagImage() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La imagen de la bandera es obligatoria");
        }
        if (raceDTO.getCircuitImage() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La imagen del circuito es obligatoria");
        }
        if (raceDTO.getFlagImage().length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La imagen de la bandera no puede superar los 255 caracteres");
        }
        if (raceDTO.getCircuitImage().length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La imagen del circuito no puede superar los 255 caracteres");
        }
        Season season = this.seasonRepository.findByNumber(raceDTO.getSeason().getNumber());

        if (season == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "No existe la temporada " + raceDTO.getSeason().getNumber());
        }

        try {
            if (raceDTO.getId() == null) {
                Race raceToSave = this.raceMapper.raceDTOToRace(raceDTO);
                raceToSave.setSeason(season);
                raceToSave.setFinished(0);
                this.raceRepository.saveAndFlush(raceToSave);

                return new ResponseEntity<>("La carrera se ha creado correctamente", HttpStatusCode.valueOf(200));
            }

            Race raceToUpdate = this.raceRepository.findByIdForUpdate(raceDTO.getId()).orElseThrow(
                    () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No se ha encontrado la carrera"));
            if (raceDTO.getFinished() != raceToUpdate.getFinished()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El estado de la carrera solo se puede cambiar al cerrar o reabrir la carrera");
            }
            if (!Objects.equals(raceToUpdate.getSeason().getId(), season.getId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "No se puede cambiar la temporada de una carrera");
            }
            if (raceToUpdate.getFinished() == 1 && !Objects.equals(raceToUpdate.getDateStart(), raceDTO.getDateStart())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Debes reabrir la carrera para cambiar la fecha");
            }
            raceToUpdate.setName(raceDTO.getName());
            raceToUpdate.setFlagImage(raceDTO.getFlagImage());
            raceToUpdate.setCircuitImage(raceDTO.getCircuitImage());
            raceToUpdate.setDateStart(raceDTO.getDateStart());
            raceToUpdate.setSeason(season);
            this.raceRepository.saveAndFlush(raceToUpdate);

            return new ResponseEntity<>("La carrera se ha actualizado correctamente", HttpStatusCode.valueOf(200));
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving race={}", raceDTO.getId(), ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Ya existe una carrera con ese nombre en la temporada o hay otro guardado simultáneo", ex);
        }
    }
}
