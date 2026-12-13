package formula.bollo.service;

import org.springframework.transaction.annotation.Transactional;

import org.springframework.cache.annotation.CacheEvict;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.HttpStatus;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Sprint;
import formula.bollo.entity.Driver;
import formula.bollo.entity.SprintPosition;
import formula.bollo.entity.Race;
import formula.bollo.mapper.SprintMapper;
import formula.bollo.model.SprintDTO;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.SprintPositionRepository;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;
import formula.bollo.utils.ResultBatchValidator;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class SprintService {

    private final RaceRepository raceRepository;
    private final DriverRepository driverRepository;
    private final SprintPositionRepository sprintPositionRepository;

    private SprintRepository sprintRepository;
    private SprintMapper sprintMapper;
    private final ResultsVersionService versions;

    public SprintService(SprintRepository sprintRepository, SprintMapper sprintMapper, ResultsVersionService versions,
            RaceRepository raceRepository, DriverRepository driverRepository, SprintPositionRepository sprintPositionRepository) {
        this.sprintRepository = sprintRepository;
        this.sprintMapper = sprintMapper;
        this.versions = versions;
        this.raceRepository = raceRepository;
        this.driverRepository = driverRepository;
        this.sprintPositionRepository = sprintPositionRepository;
    }

    /**
     * Orders a list of SprintDTO objects by their positions (if available).
     *
     * @param sprintDTOs The list of SprintDTO objects to be ordered.
     */
    public List<SprintDTO> orderSprintsByPoints(List<SprintDTO> sprintDTOs) {
        Comparator<SprintDTO> pointsComparator = Comparator
                .comparing(sprint -> sprint.getPosition() != null ? sprint.getPosition().getPositionNumber() : null,
                        Comparator.nullsLast(Integer::compareTo));
        Collections.sort(sprintDTOs, pointsComparator);
        return sprintDTOs;
    }

    /**
     * Saves a list of SprintDTO objects to the repository.
     *
     * @param sprintDTOs The list of SprintDTO objects to be saved.
     */
    @Transactional
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    public ResponseEntity<String> saveSprints(List<SprintDTO> sprintDTOs, String version) {
        if (!ResultBatchValidator.isValidSprints(sprintDTOs)) {
            return ResponseEntity.badRequest().body("El lote de sprints no es valido");
        }
        int raceId = sprintDTOs.getFirst().getRace().getId().intValue();
        versions.requireCurrent(raceId, version, true);
        List<Sprint> sprintsToSave = this.sprintMapper.convertSprintsDTOToSprints(sprintDTOs);
        Race race = raceRepository.findById(sprintDTOs.getFirst().getRace().getId()).orElse(null);
        Map<Long, Driver> drivers = driverRepository.findAllById(sprintDTOs.stream()
                .map(sprint -> sprint.getDriver().getId()).toList()).stream()
                .collect(Collectors.toMap(Driver::getId, driver -> driver));
        Map<Long, SprintPosition> positions = sprintPositionRepository.findAllById(sprintDTOs.stream()
                .filter(sprint -> sprint.getPosition() != null).map(sprint -> sprint.getPosition().getId())
                .distinct().toList()).stream()
                .collect(Collectors.toMap(SprintPosition::getId, position -> position));
        if (!ResultBatchValidator.resolveSprints(sprintDTOs, sprintsToSave, race,
                drivers::get, positions::get)) {
            return ResponseEntity.badRequest().body("El lote de sprints no es valido");
        }
        sprintsToSave.forEach(sprint -> sprint.setId(null));
        try {
            List<Sprint> existingSprints = this.sprintRepository
                    .findByRaceId(sprintDTOs.get(0).getRace().getId().intValue());

            if (!existingSprints.isEmpty()) {
                sprintRepository.deleteAll(existingSprints);
                // Ejecutar los borrados antes de insertar filas con la misma clave única.
                sprintRepository.flush();
            }

            sprintRepository.saveAllAndFlush(sprintsToSave);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving sprints race={}", raceId, ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Otro guardado simultáneo ha modificado esta carrera. Vuelve a intentarlo", ex);
        }

        return ResponseEntity.ok().headers(Constants.HEADERS_TEXT_PLAIN)
                .header(ResultsVersion.HEADER, versions.current(raceId, true))
                .body("Resultados de la sprint guardados correctamente");
    }

    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> deleteSprints(Integer raceId) {
        versions.lockRace(raceId);
        sprintRepository.deleteByRaceId(raceId);

        return new ResponseEntity<>("Resultados de la sprint borrados correctamente", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }
}
