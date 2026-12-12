package formula.bollo.controller;

import java.security.Principal;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import formula.bollo.model.AdminPricesDTO;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.model.FantasyElectionDTO;
import formula.bollo.model.FantasyClasificationDTO;
import formula.bollo.model.FantasyPointsDriverDTO;
import formula.bollo.model.FantasyPointsTeamDTO;
import formula.bollo.model.FantasyPriceDriverDTO;
import formula.bollo.model.FantasyPriceTeamDTO;
import formula.bollo.service.FantasyElectionService;
import formula.bollo.service.FantasyClasificationService;
import formula.bollo.service.FantasyPriceService;
import formula.bollo.utils.Constants;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_FANTASY })
@Tag(name = Constants.TAG_FANTASY, description = Constants.TAG_FANTASY_SUMMARY)
public class FantasyController {

    private FantasyClasificationService fantasyClasificationService;
    private FantasyPriceService fantasyPriceService;
    private FantasyElectionService fantasyElectionService;
    private final StatisticsRequestValidator validator;

    public FantasyController(
            FantasyClasificationService fantasyClasificationService,
            FantasyPriceService fantasyPriceService,
            FantasyElectionService fantasyElectionService,
            StatisticsRequestValidator validator) {
        this.fantasyClasificationService = fantasyClasificationService;
        this.fantasyPriceService = fantasyPriceService;
        this.fantasyElectionService = fantasyElectionService;
        this.validator = validator;
    }

    @GetMapping(path = "/adminPrices", produces = MediaType.APPLICATION_JSON_VALUE)
    public AdminPricesDTO getAdminPrices(@RequestParam Integer raceId) {
        return fantasyPriceService.getAdminPrices(raceId);
    }

    @PutMapping(path = "/adminPrices", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> saveAdminPrices(@RequestParam Integer raceId,
            @RequestBody AdminPricesDTO.Update prices) {
        return fantasyPriceService.saveAdminPrices(raceId, prices);
    }

    @GetMapping(path = "/electionStatus", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Boolean> getElectionStatus() {
        return Map.of("enabled", fantasyElectionService.isElectionEnabled());
    }

    @Operation(summary = "Save fantasy Election", tags = Constants.TAG_FANTASY)
    @SecurityRequirement(name = "Bearer Authentication")
    @PostMapping(path = "/saveFantasyElection", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> saveFantasyElection(@RequestBody FantasyElectionDTO fantasyElectionDTO,
            Principal principal) {
        if (principal == null) {
            return new ResponseEntity<>("Solo puedes guardar tu propia elección", HttpStatusCode.valueOf(403));
        }
        log.info("Guardo la eleccion del fantasy del usuario autenticado");
        return this.fantasyElectionService.saveFantasyElection(fantasyElectionDTO, principal.getName());
    }

    @Operation(summary = "Get all drivers' prices", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/allDriverPrices", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPriceDriverDTO> getAllDriverPrices(@RequestParam Integer raceId) {
        log.debug("Coger todos los precios del fantasy de los pilotos de la carrera {}", raceId);
        return this.fantasyPriceService.getAllDriverPrices(raceId);
    }

    @Operation(summary = "Get teams' prices", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/allTeamPrices", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPriceTeamDTO> getAllTeamPrices(@RequestParam Integer raceId) {
        log.debug("Coger todos los precios del fantasy de los equipos de la carrera {}", raceId);
        return this.fantasyPriceService.getAllTeamPrices(raceId);
    }

    @Operation(summary = "Get fantasy election", tags = Constants.TAG_FANTASY)
    @SecurityRequirement(name = "Bearer Authentication")
    @Transactional(readOnly = true)
    @GetMapping(path = "/fantasyElection", produces = MediaType.APPLICATION_JSON_VALUE)
    public FantasyElectionDTO getFantasyElection(@RequestParam int raceId, Principal principal) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(403));
        }
        log.debug("Coger la eleccion del fantasy del usuario autenticado y de la carrera {}", raceId);
        return this.fantasyElectionService.getFantasyElection(raceId, principal.getName());
    }

    @Operation(summary = Constants.FANTASY_CLASIFICATION_SUMMARY, tags = Constants.TAG_FANTASY)
    @GetMapping(path = "/clasification", produces = MediaType.APPLICATION_JSON_VALUE)
    public FantasyClasificationDTO getFantasyClasification(@RequestParam Integer numberSeason) {
        validator.validateSeasonBadRequest(numberSeason);
        return this.fantasyClasificationService.getFantasyClasification(numberSeason);
    }

    @Operation(summary = "Get driver's prices", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/driverPrice", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPriceDriverDTO> getDriverPrices(@RequestParam Integer driverId) {
        log.debug("Coger los precios del fantasy del piloto{}", driverId);
        return this.fantasyPriceService.getDriverPrices(driverId);
    }

    @Operation(summary = "Get driver's points", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/driverPoints", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPointsDriverDTO> getDriverPoints(@RequestParam Integer driverId) {
        log.debug("Coger los puntos del fantasy del piloto {}", driverId);
        return this.fantasyPriceService.getDriverPoints(driverId);
    }

    @Operation(summary = "Get team's prices", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/teamPrice", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPriceTeamDTO> getTeamPrice(@RequestParam Integer teamId) {
        log.debug("Coger los precios del fantasy del equipo {}", teamId);
        return this.fantasyPriceService.getTeamPrice(teamId);
    }

    @Operation(summary = "Get team's points", tags = Constants.TAG_FANTASY)
    @Transactional(readOnly = true)
    @GetMapping(path = "/teamPoints", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<FantasyPointsTeamDTO> getTeamPoints(@RequestParam Integer teamId) {
        log.debug("Coger los puntos del fantasy del equipo {}", teamId);
        return this.fantasyPriceService.getTeamPoints(teamId);
    }
}
