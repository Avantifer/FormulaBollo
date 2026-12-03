package formula.bollo.controller;

import java.util.List;

import jakarta.servlet.http.HttpServletResponse;
import java.util.Objects;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import formula.bollo.mapper.SprintMapper;
import formula.bollo.model.SprintDTO;
import formula.bollo.model.RaceDTO;
import formula.bollo.repository.SprintRepository;
import formula.bollo.service.SprintService;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_SPRINT })
@Tag(name = Constants.TAG_SPRINT, description = Constants.TAG_SPRINT_SUMMARY)
public class SprintController {

    private SprintRepository sprintRepository;
    private SprintMapper sprintMapper;
    private SprintService sprintService;

    public SprintController(SprintRepository sprintRepository, SprintMapper sprintMapper, SprintService sprintService) {
        this.sprintRepository = sprintRepository;
        this.sprintMapper = sprintMapper;
        this.sprintService = sprintService;
    }

    @Operation(summary = "Get sprints per race", tags = Constants.TAG_SPRINT)
    @Transactional(readOnly = true)
    @GetMapping(path = "/race", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<SprintDTO> getSprintsPerRace(@RequestParam Integer raceId, HttpServletResponse response) {
        log.info("Coger las sprints por la carrera {}", raceId);
        var rows = this.sprintRepository.findByRaceId(raceId);
        response.setHeader(ResultsVersion.HEADER, ResultsVersion.sprints(rows));
        return this.sprintService.orderSprintsByPoints(this.sprintMapper.convertSprintsToSprintsDTO(rows));
    }

    @Operation(summary = "Save sprints", tags = Constants.TAG_SPRINT)
    @SecurityRequirement(name = "Bearer Authentication")
    @PutMapping(path = "/save", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> saveSprintsCircuit(@RequestBody List<SprintDTO> sprintDTOs,
            @RequestHeader(name = ResultsVersion.HEADER, required = false) String version) {
        log.info("Guardar sprints: carreras={}, cantidad={}", sprintDTOs == null ? List.of() : sprintDTOs.stream()
                .filter(Objects::nonNull).map(SprintDTO::getRace).filter(Objects::nonNull)
                .map(RaceDTO::getId).filter(Objects::nonNull).distinct().toList(),
                sprintDTOs == null ? 0 : sprintDTOs.size());
        return this.sprintService.saveSprints(sprintDTOs, version);
    }

    @Operation(summary = "Delete sprints", tags = Constants.TAG_RESULT)
    @SecurityRequirement(name = "Bearer Authentication")
    @DeleteMapping(path = "/delete", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> deleteSprints(@RequestParam Integer raceId) {
        log.info("Eliminar los siguientes resultados {}", raceId);
        return this.sprintService.deleteSprints(raceId);
    }
}
