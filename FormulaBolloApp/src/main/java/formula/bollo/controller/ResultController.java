package formula.bollo.controller;

import java.util.List;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.MediaType;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.DriverPointsDTO;
import formula.bollo.model.ResultDTO;
import formula.bollo.model.ResultTeamDTO;
import formula.bollo.repository.ResultRepository;
import formula.bollo.service.RaceCloseService;
import formula.bollo.service.ResultService;
import formula.bollo.service.ResultsVersionService;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_RESULT })
@Tag(name = Constants.TAG_RESULT, description = Constants.TAG_RESULT_SUMMARY)
public class ResultController {

    private ResultRepository resultRepository;
    private ResultMapper resultMapper;
    private ResultService resultService;
    private final StatisticsRequestValidator validator;
    private RaceCloseService raceCloseService;
    private final ResultsVersionService versions;

    public ResultController(ResultRepository resultRepository, ResultMapper resultMapper, ResultService resultService,
            StatisticsRequestValidator validator, RaceCloseService raceCloseService, ResultsVersionService versions) {
        this.resultRepository = resultRepository;
        this.resultMapper = resultMapper;
        this.resultService = resultService;
        this.validator = validator;
        this.raceCloseService = raceCloseService;
        this.versions = versions;
    }

    @Operation(summary = "Get results total per driver", tags = Constants.TAG_RESULT)
    @GetMapping(path = "/totalPerDriver", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<DriverPointsDTO> getTotalResultsPerDriver(
            @RequestParam Integer season,
            @RequestParam(required = false) Integer numResults) {
        if (numResults != null && numResults < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El numero de resultados no puede ser negativo");
        }
        validator.validateSeason(season);
        log.debug("Coger todos los resultados de la temporada {} y con la cantidad de {}", season, numResults);
        List<DriverPointsDTO> results = this.resultService.getTotalResultsPerDriver(season);
        return numResults == null ? results : results.subList(0, Math.min(numResults, results.size()));
    }

    @Operation(summary = "Get results total per indicated driver", tags = Constants.TAG_RESULT)
    @PostMapping(path = "/totalPerSpecificDrivers", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<DriverPointsDTO> getTotalResultsSpecificPerDriver(@RequestParam("season") Integer seasonNumber,
            @RequestBody(required = false) List<Long> ids) {
        validator.validateSeason(seasonNumber);
        List<Long> canonicalIds = validator.canonicalIds(ids);
        if (canonicalIds.isEmpty()) {
            return List.of();
        }
        log.info("Coger resultados de la temporada {} para {} pilotos", seasonNumber, ids.size());
        return this.resultService.getTotalResultsSpecificPerDriver(seasonNumber, canonicalIds);
    }

    @Operation(summary = "Get results per race by pilots", tags = Constants.TAG_RESULT)
    @Transactional(readOnly = true)
    @GetMapping(path = "/raceByPilots", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<ResultDTO> getResultsPerRacePilots(@RequestParam Integer raceId, HttpServletResponse response) {
        log.debug("Coger los resultados agrupados por pilotos de la carrera {}", raceId);
        var rows = this.resultRepository.findByRaceId(raceId);
        response.setHeader(ResultsVersion.HEADER, versions.results(raceId, rows));
        return this.resultService.orderResultsByPoints(this.resultMapper.convertResultsToResultsDTO(rows));
    }

    @Operation(summary = "Get results per race by teams", tags = Constants.TAG_RESULT)
    @Transactional(readOnly = true)
    @GetMapping(path = "/raceByTeams", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<ResultTeamDTO> getResultsPerRaceTeams(@RequestParam Integer raceId) {
        log.debug("Coger los resultados agrupados por equipos de la carrera {}", raceId);
        return this.resultService.orderResultsByPointsByTeams(
                this.resultMapper.convertResultsToResultsDTO(this.resultRepository.findByRaceId(raceId)));
    }

    @Operation(summary = "Delete results", tags = Constants.TAG_RESULT)
    @SecurityRequirement(name = "Bearer Authentication")
    @DeleteMapping(path = "/delete", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> deleteResults(@RequestParam Integer raceId) {
        log.info("Eliminar los siguientes resultados {}", raceId);
        return this.raceCloseService.reopenRace(raceId);
    }
}
