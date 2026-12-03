package formula.bollo.controller;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import formula.bollo.model.RaceCloseDTO;
import formula.bollo.service.RaceCloseService;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.log4j.Log4j2;

@RestController
@Log4j2
@RequestMapping(Constants.ENDPOINT_RACE)
@Tag(name = Constants.TAG_RACE, description = Constants.TAG_RACE_SUMMARY)
public class RaceCloseController {
    private final RaceCloseService raceCloseService;

    public RaceCloseController(RaceCloseService raceCloseService) {
        this.raceCloseService = raceCloseService;
    }

    @Operation(summary = "Close a race with results, Fantasy points and next race prices", tags = Constants.TAG_RACE)
    @SecurityRequirement(name = "Bearer Authentication")
    @PutMapping(path = "/close", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> closeRace(@RequestBody RaceCloseDTO request,
            @RequestHeader(name = ResultsVersion.HEADER, required = false) String version) {
        ResponseEntity<String> response = raceCloseService.closeRace(request, version);
        if (response.getStatusCode().is2xxSuccessful()) {
            log.info("Carrera cerrada: raceId={}, resultados={}", request.race().getId(), request.results().size());
        }
        return response;
    }
}
