package formula.bollo.controller;

import java.util.List;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import formula.bollo.mapper.TeamMapper;
import formula.bollo.model.TeamDTO;
import formula.bollo.model.TeamInfoDTO;
import formula.bollo.model.TeamWithDriversDTO;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.TeamRepository;
import formula.bollo.service.TeamService;
import formula.bollo.utils.Constants;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_TEAMS })
@Tag(name = Constants.TAG_TEAM, description = Constants.TAG_TEAM_SUMMARY)
public class TeamController {

    private TeamRepository teamRepository;
    private DriverRepository driverRepository;

    private TeamMapper teamMapper;

    private TeamService teamService;
    private final StatisticsRequestValidator validator;

    public TeamController(
            TeamRepository teamRepository,
            DriverRepository driverRepository,
            TeamMapper teamMapper,
            TeamService teamService,
            StatisticsRequestValidator validator) {
        this.teamRepository = teamRepository;
        this.driverRepository = driverRepository;
        this.teamMapper = teamMapper;
        this.teamService = teamService;
        this.validator = validator;
    }

    @Operation(summary = "Get all teams", tags = Constants.TAG_TEAM)
    @Transactional(readOnly = true)
    @GetMapping(path = "/all", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<TeamDTO> getAllTeams(@RequestParam Integer season) {
        log.debug("Coger todos los equipos de la temporada {}", season);
        return teamMapper.convertTeamsToTeamsDTO(teamRepository.findBySeason(season));
    }

    @Operation(summary = "Get all teams with their drivers", tags = Constants.TAG_TEAM)
    @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
    @Transactional(readOnly = true)
    @GetMapping(path = "/withDrivers", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<TeamWithDriversDTO> getAllTeamsWithDrivers(@RequestParam Integer season) {
        log.debug("Coger todos los equipos con sus pilotos de la temporada {}", season);
        validator.validateSeasonBadRequest(season);
        return teamService.getTeamWithDriversDTO(driverRepository.findAllBySeason(season));
    }

    @Operation(summary = "Get info of a team", tags = Constants.TAG_TEAM)
    @GetMapping(path = "/infoTeamByName", produces = MediaType.APPLICATION_JSON_VALUE)
    public TeamInfoDTO getInfoTeamByName(@RequestParam(required = false) Integer season,
            @RequestParam String teamName) {
        log.debug("Coger la informacion del equipo {} de la temporada {}", teamName, season);
        int normalizedSeason = season == null ? 0 : season;
        return teamRepository.findCanonicalNames(normalizedSeason, teamName.strip()).stream().findFirst()
                .map(name -> teamService.getInfoTeamByName(normalizedSeason, name)).orElse(null);
    }

}
