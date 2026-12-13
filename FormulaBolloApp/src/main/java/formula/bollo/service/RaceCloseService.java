package formula.bollo.service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Race;
import formula.bollo.entity.Driver;
import formula.bollo.entity.Season;
import formula.bollo.model.RaceCloseDTO;
import formula.bollo.model.RaceDTO;
import formula.bollo.model.SeasonDTO;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;
import formula.bollo.utils.ResultBatchValidator;
import jakarta.persistence.EntityManager;
import lombok.extern.log4j.Log4j2;

@Service
@Log4j2
public class RaceCloseService {
    private final ResultService resultService;
    private final RaceService raceService;
    private final FantasyPointsService fantasyPointsService;
    private final FantasyPriceService fantasyPriceService;
    private final EntityManager entityManager;
    private final ResultsVersionService versions;
    private final boolean electionEnabled;

    public RaceCloseService(ResultService resultService, RaceService raceService, FantasyPointsService fantasyPointsService,
            FantasyPriceService fantasyPriceService, EntityManager entityManager, ResultsVersionService versions,
            @Value("${fantasy.election.enabled:false}") boolean electionEnabled) {
        this.resultService = resultService;
        this.raceService = raceService;
        this.fantasyPointsService = fantasyPointsService;
        this.fantasyPriceService = fantasyPriceService;
        this.entityManager = entityManager;
        this.versions = versions;
        this.electionEnabled = electionEnabled;
    }

    @Transactional
    public ResponseEntity<String> closeRace(RaceCloseDTO request, String version) {
        RaceDTO race = request.race();
        if (race == null || race.getId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debes indicar la carrera");
        }
        versions.requireCurrent(race.getId().intValue(), version, false);
        raceService.requireCurrentSeasonRace(race.getId().intValue());
        if (!ResultBatchValidator.isValidResults(request.results())
                || request.results().stream().anyMatch(result -> !race.getId().equals(result.getRace().getId()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El lote de resultados no es valido");
        }
        completeStep(resultService.saveResults(request.results()));
        Race storedRace = entityManager.find(Race.class, race.getId());
        // El formulario puede estar obsoleto: solo la fecha se edita al cerrar.
        race.setName(storedRace.getName());
        race.setFlagImage(storedRace.getFlagImage());
        race.setCircuitImage(storedRace.getCircuitImage());
        Season season = storedRace.getSeason();
        race.setSeason(new SeasonDTO(season.getId(), season.getName(), season.getNumber(), Integer.toString(season.getYear())));
        race.setFinished(storedRace.getFinished());
        ResponseEntity<String> raceResponse = raceService.saveRace(race);
        storedRace.setFinished(1);
        completeStep(raceResponse);
        Map<String, Integer> driverHistory = fantasyPriceService.effectiveDriverHistory(race.getId().intValue());
        List<Driver> missing = electionEnabled ? List.of()
                : fantasyPriceService.missingDriverPrices(race.getId().intValue(), driverHistory);
        String fantasyMessage;
        if (missing.isEmpty()) {
            completeStep(fantasyPointsService.saveDriverTeamPoints(race.getId().intValue(), driverHistory));
            ResponseEntity<String> prices = fantasyPriceService.saveDriverTeamPrices(race.getId().intValue(), driverHistory);
            completeStep(prices);
            fantasyMessage = prices.getBody();
        } else {
            log.warn("Fantasy no calculado: raceId={}, driverIds={}", race.getId(), missing.stream().map(Driver::getId).toList());
            fantasyMessage = "Fantasy no calculado: faltan precios de "
                    + missing.stream().map(Driver::getName).collect(Collectors.joining(", "))
                    + ". Reabre y cierra la carrera tras fijar los precios para calcularlo.";
        }
        ResponseEntity<String> response = ResponseEntity.ok().headers(Constants.HEADERS_TEXT_PLAIN)
                .header(ResultsVersion.HEADER, versions.current(race.getId().intValue(), false))
                .body("Carrera cerrada correctamente. " + fantasyMessage);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            Long raceId = race.getId();
            int resultCount = request.results().size();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    log.info("Carrera cerrada: raceId={}, resultados={}", raceId, resultCount);
                }
            });
        }
        return response;
    }

    @Transactional
    public ResponseEntity<String> reopenRace(int raceId) {
        versions.lockRace(raceId);
        Race race = raceService.requireCurrentSeasonRace(raceId);
        ResponseEntity<String> response = resultService.deleteResults(raceId);
        fantasyPointsService.deleteDriverTeamPoints(raceId);
        race.setFinished(0);
        return response;
    }

    private void completeStep(ResponseEntity<String> response) {
        if (!response.getStatusCode().is2xxSuccessful()) {
            // Returned errors must leave the transaction through the same rollback path as thrown errors.
            throw new ResponseStatusException(response.getStatusCode(), response.getBody());
        }
        // Each legacy HTTP request read fresh database fields, including position points and driver teams.
        entityManager.flush();
        entityManager.clear();
    }
}
