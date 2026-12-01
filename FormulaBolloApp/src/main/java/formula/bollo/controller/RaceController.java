package formula.bollo.controller;

import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Optional;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;

import formula.bollo.entity.Race;
import formula.bollo.mapper.RaceMapper;
import formula.bollo.model.RaceDTO;
import formula.bollo.repository.RaceRepository;
import formula.bollo.service.RaceService;
import formula.bollo.utils.Constants;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_RACE })
@Tag(name = Constants.TAG_RACE, description = Constants.TAG_RACE_SUMMARY)
public class RaceController {

    private RaceRepository raceRepository;
    private RaceMapper raceMapper;
    private RaceService raceService;

    public RaceController(RaceRepository raceRepository, RaceMapper raceMapper, RaceService raceService) {
        this.raceRepository = raceRepository;
        this.raceMapper = raceMapper;
        this.raceService = raceService;
    }

    @Operation(summary = "Get all races", tags = Constants.TAG_RACE)
    @Transactional(readOnly = true)
    @GetMapping(path = "/all", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<RaceDTO> getAllRaces(@RequestParam Integer season) {
        log.info("Coger todas las carreras de la temporada " + season);
        return this.raceMapper.convertRacesToRacesDTO(raceRepository.findBySeason(season));
    }

    @Operation(summary = "Get all races finished and the next one", tags = Constants.TAG_RACE)
    @Transactional(readOnly = true)
    @GetMapping(path = "/allFinishedAndActual", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<RaceDTO> getAllFinishedAndActual(@RequestParam Integer season) {
        log.info("Coger todas las carreras terminadas y la siguiente de la temporada " + season);
        List<Race> races = new ArrayList<>(this.raceRepository.findAllFinished(season));
        Optional<Race> raceActual = this.raceRepository.findActualBySeason(season);

        if (raceActual.isPresent()) {
            races.add(raceActual.get());
        }
        races.sort(Comparator.comparing(Race::getDateStart).thenComparing(Race::getId));

        return this.raceMapper.convertRacesToRacesDTO(races);
    }

    @Operation(summary = "Get actual race", tags = Constants.TAG_RACE)
    @Transactional(readOnly = true)
    @GetMapping(path = "/actual", produces = MediaType.APPLICATION_JSON_VALUE)
    public RaceDTO getActualRace() {
        log.info("Coger la carrera actual");
        Optional<Race> raceActual = this.raceRepository.findActualBySeason(Constants.ACTUAL_SEASON);
        return this.raceMapper.raceToRaceDTO(raceActual.isPresent() ? raceActual.get() : new Race());
    }

    @Operation(summary = "Save a race", tags = Constants.TAG_RACE)
    @SecurityRequirement(name = "Bearer Authentication")
    @PutMapping(path = "/save", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> saveRace(@RequestBody RaceDTO raceDTO) {
        log.info("Guardar la carrera " + raceDTO.toString());
        return raceService.saveRace(raceDTO);
    }
}
