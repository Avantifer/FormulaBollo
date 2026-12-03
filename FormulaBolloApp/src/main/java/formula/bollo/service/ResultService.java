package formula.bollo.service;

import org.springframework.transaction.annotation.Transactional;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.CacheEvict;

import formula.bollo.utils.ChampionshipOrder;
import formula.bollo.utils.ChampionshipOrder.Score;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatusCode;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Result;
import formula.bollo.entity.Race;
import formula.bollo.entity.Sprint;
import formula.bollo.enums.PositionChange;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.DriverPointsDTO;
import formula.bollo.model.ResultDTO;
import formula.bollo.model.ResultTeamDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.PositionRepository;
import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultBatchValidator;
import formula.bollo.utils.ResultPoints;
import formula.bollo.utils.PrincipalDriver;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class ResultService {

    private final RaceRepository raceRepository;
    private final DriverRepository driverRepository;
    private final PositionRepository positionRepository;

    private ResultRepository resultRepository;
    private SprintRepository sprintRepository;

    private ResultMapper resultMapper;
    private DriverMapper driverMapper;

    public ResultService(
            ResultRepository resultRepository,
            SprintRepository sprintRepository,
            ResultMapper resultMapper,
            DriverMapper driverMapper,
            RaceRepository raceRepository,
            DriverRepository driverRepository,
            PositionRepository positionRepository) {
        this.resultRepository = resultRepository;
        this.sprintRepository = sprintRepository;
        this.resultMapper = resultMapper;
        this.driverMapper = driverMapper;
        this.raceRepository = raceRepository;
        this.driverRepository = driverRepository;
        this.positionRepository = positionRepository;
    }

    /**
     * Calculates the total points for each driver based on race results and
     * sprints.
     * 
     * @param results             The list of race results for the season.
     * @param sprints             The list of sprint results for the season. Can be
     *                            empty.
     * @param totalPointsByDriver A map where the key is the DriverDTO, and the
     *                            value is the total points for that driver.
     * @return A sorted list of DriverPointsDTO objects, representing the total
     *         points per driver in descending order.
     */
    public List<DriverPointsDTO> setTotalPointsByDriver(List<Result> results, List<Sprint> sprints,
            Map<DriverDTO, Integer> totalPointsByDriver) {

        setTotalResultPointsByDriver(results, totalPointsByDriver);

        if (!sprints.isEmpty()) {
            setTotalSprintsPointsByDriver(sprints, totalPointsByDriver);
        }

        return reOrderDriverPoints(totalPointsByDriver, results, false);
    }

    /**
     * Suma los puntos de unos resultados y sprints (vuelta rápida incluso sin terminar la carrera),
     * sin calcular la clasificación ni los cambios de posición.
     */
    public int sumPoints(List<Result> results, List<Sprint> sprints) {
        int racePoints = results.stream()
                .mapToInt(ResultPoints::calculate)
                .sum();
        int sprintPoints = sprints.stream()
                .filter(sprint -> sprint.getPosition() != null)
                .mapToInt(sprint -> sprint.getPosition().getPoints())
                .sum();
        return racePoints + sprintPoints;
    }

    /**
     * Reorder all points in the case that the same pilot races for more than one
     * team
     * 
     * @param totalPointsByDriver A map where the key is the DriverDTO, and the
     *                            value is the total points for that driver.
     * @return A sorted list of DriverPointsDTO objects, representing the total
     *         points per driver in descending order.
     */
    private List<DriverPointsDTO> reOrderDriverPoints(Map<DriverDTO, Integer> totalPointsByDriver,
            List<Result> results, boolean allSeasons) {

        Map<String, DriverPointsDTO> mergedDrivers = new HashMap<>();
        Comparator<DriverDTO> principalDriver = PrincipalDriver.order(driver -> driver.getSeason().getNumber(), DriverDTO::getId);

        for (Map.Entry<DriverDTO, Integer> entry : totalPointsByDriver.entrySet()) {
            DriverDTO currentDriver = entry.getKey();
            int points = entry.getValue();

            String uniqueKey = driverKey(currentDriver, allSeasons);

            if (mergedDrivers.containsKey(uniqueKey)) {
                DriverPointsDTO existing = mergedDrivers.get(uniqueKey);
                existing.setTotalPoints(existing.getTotalPoints() + points);
                if (principalDriver.compare(currentDriver, existing.getDriver()) < 0) {
                    existing.setDriver(currentDriver);
                }
            } else {
                mergedDrivers.put(uniqueKey, new DriverPointsDTO(currentDriver, points));
            }
        }

        for (Result result : results) {
            DriverPointsDTO entry = mergedDrivers.get(driverKey(result.getDriver(), allSeasons));
            if (result.getPosition() != null) {
                if (result.getPosition().getPositionNumber() == 1) entry.setWins(entry.getWins() + 1);
                if (result.getPosition().getPositionNumber() == 2) entry.setSeconds(entry.getSeconds() + 1);
            }
        }
        List<DriverPointsDTO> driverPointsDTOs = mergedDrivers.values().stream()
                .sorted(ChampionshipOrder.comparator(ResultService::score)).toList();
        rankDrivers(driverPointsDTOs);

        results.stream().map(Result::getRace)
                .max(Comparator.comparing(Race::getDateStart, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(Race::getId))
                .ifPresent(race -> this.getOverallPositionChanges(driverPointsDTOs, race.getId().intValue(), allSeasons));

        return driverPointsDTOs;
    }

    /**
     * Retrieves the total results per driver for the current season.
     *
     * @param numResults The optional number of drivers to return. If null, all
     *                   drivers will be returned.
     * @return A list of DriverPointsDTO objects, representing each driver's total
     *         points for the season.
     */
    @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
    public List<DriverPointsDTO> getTotalResultsPerDriver(Integer seasonNumber, Integer numResults) {
        if (numResults != null && numResults < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El numero de resultados no puede ser negativo");
        }
        List<Result> results;

        if (seasonNumber == 0) {
            results = resultRepository.findAll();
        } else {
            results = resultRepository.findBySeason(seasonNumber);
        }

        Map<DriverDTO, Integer> totalPointsByDriver = new HashMap<>();
        List<Sprint> sprints;

        if (seasonNumber == 0) {
            sprints = sprintRepository.findPublished();
        } else {
            sprints = sprintRepository.findBySeason(seasonNumber);
        }

        setTotalResultPointsByDriver(results, totalPointsByDriver);
        setTotalSprintsPointsByDriver(sprints, totalPointsByDriver);
        List<DriverPointsDTO> driverPointsDTOList = reOrderDriverPoints(totalPointsByDriver, results, seasonNumber == 0);

        if (numResults != null && numResults < driverPointsDTOList.size()) {
            return driverPointsDTOList.subList(0, numResults);
        }

        return driverPointsDTOList;
    }

    /**
     * Retrieves the total results per driver for the current season.
     *
     * @param seasonNumber The number of the season. If not season selected is 0.
     * @param ids          The ids of the drivers.
     * @return A list of DriverPointsDTO objects, representing each driver's total
     *         points for the season.
     */
    @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
    @Transactional
    public List<DriverPointsDTO> getTotalResultsSpecificPerDriver(Integer seasonNumber, List<Long> ids) {
        List<Result> results;
        List<Sprint> sprints;

        if (seasonNumber == 0) {
            results = resultRepository.findByDriverIds(ids);
            sprints = sprintRepository.findByDriverIds(ids);
        } else {
            results = resultRepository.findBySeasonAndDrivers(seasonNumber, ids);
            sprints = sprintRepository.findBySeasonAndDrivers(seasonNumber, ids);
        }

        Map<DriverDTO, Integer> totalPointsByDriver = new HashMap<>();
        setTotalResultPointsByDriver(results, totalPointsByDriver);
        setTotalSprintsPointsByDriver(sprints, totalPointsByDriver);
        return reOrderDriverPoints(totalPointsByDriver, results, seasonNumber == 0);
    }

    /**
     * Calculates and sets total points for race results by driver.
     *
     * @param results             The list of race results.
     * @param totalPointsByDriver A map to store total points by driver.
     */
    private void setTotalResultPointsByDriver(List<Result> results, Map<DriverDTO, Integer> totalPointsByDriver) {
        results.stream().forEach((Result result) -> {
            DriverDTO driverDTO = driverMapper.driverToDriverDTO(result.getDriver());
            int points = ResultPoints.calculate(result);

            addPointsToDriver(driverDTO, points, totalPointsByDriver);
        });
    }

    /**
     * Calculates and sets total points for sprint results by driver.
     *
     * @param sprints             The list of sprint results.
     * @param totalPointsByDriver A map to store total points by driver.
     */
    private void setTotalSprintsPointsByDriver(List<Sprint> sprints, Map<DriverDTO, Integer> totalPointsByDriver) {
        sprints.stream().forEach((Sprint sprint) -> {
            DriverDTO driverDTO = driverMapper.driverToDriverDTO(sprint.getDriver());
            int points = 0;

            if (sprint.getPosition() != null) {
                points = sprint.getPosition().getPoints();
            }

            addPointsToDriver(driverDTO, points, totalPointsByDriver);
        });
    }

    /**
     * Orders a list of ResultDTO objects by their positions (if available).
     *
     * @param resultDTOs The list of ResultDTO objects to be ordered.
     */
    public List<ResultDTO> orderResultsByPoints(List<ResultDTO> resultDTOs) {
        Comparator<ResultDTO> pointsComparator = Comparator
                .comparing(result -> result.getPosition() != null ? result.getPosition().getPositionNumber() : null,
                        Comparator.nullsLast(Integer::compareTo));
        Collections.sort(resultDTOs, pointsComparator);

        return resultDTOs;
    }

    /**
     * Orders a list of ResultDTO objects by their positions ordered by teams (if
     * available).
     *
     * @param resultDTOs The list of ResultDTO objects to be ordered.
     */
    public List<ResultTeamDTO> orderResultsByPointsByTeams(List<ResultDTO> resultDTOs) {
        Map<Long, ResultTeamDTO> teamPointsMap = new HashMap<>();

        for (ResultDTO result : resultDTOs) {
            int points = ResultPoints.calculate(result);
            TeamDTO team = result.getDriver().getTeam();

            ResultTeamDTO teamEntry = teamPointsMap.computeIfAbsent(team.getId(),
                    id -> new ResultTeamDTO(result.getRace(), new ArrayList<>(), 0, 0, 0));

            teamEntry.setTotalPoints(teamEntry.getTotalPoints() + points);
            teamEntry.setHasFastLap(teamEntry.getHasFastLap() + result.getFastlap());
            teamEntry.setHasPole(teamEntry.getHasPole() + result.getPole());
            teamEntry.getResults().add(result);
        }

        List<ResultTeamDTO> teamPointsList = new ArrayList<>(teamPointsMap.values());
        teamPointsList.forEach(team -> team.getResults().sort(
                Comparator.comparingInt((ResultDTO result) -> ResultPoints.calculate(result)).reversed()
                        .thenComparing(result -> result.getDriver().getId())));
        teamPointsList.sort(Comparator.comparingInt(ResultTeamDTO::getTotalPoints).reversed());

        return teamPointsList;
    }

    /**
     * Adds points to the specified driver in the totalPointsByDriver map.
     *
     * @param driverDTO           The DriverDTO object representing the driver.
     * @param points              The number of points to add to the driver.
     * @param totalPointsByDriver A map where the key is the DriverDTO, and the
     *                            value is the total points for that driver.
     */
    private void addPointsToDriver(DriverDTO driverDTO, int points, Map<DriverDTO, Integer> totalPointsByDriver) {
        totalPointsByDriver.merge(driverDTO, points, Integer::sum);
    }

    /**
     * Save results.
     *
     * @param resultDTOs The list of result to save.
     */
    @Transactional
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    public ResponseEntity<String> saveResults(List<ResultDTO> resultDTOs) {
        if (resultDTOs == null || resultDTOs.isEmpty()) {
            log.error("Hubo un error al guardar los resultados por estan vacios");
            return new ResponseEntity<>("No hay resultados", Constants.HEADERS_TEXT_PLAIN, HttpStatusCode.valueOf(400));
        }

        if (!ResultBatchValidator.isValidResults(resultDTOs)) {
            return ResponseEntity.badRequest().body("El lote de resultados no es valido");
        }

        List<Result> resultsToSave = this.resultMapper.convertResultsDTOToResults(resultDTOs);
        Race race = raceRepository.findById(resultDTOs.getFirst().getRace().getId()).orElse(null);
        if (!ResultBatchValidator.resolveResults(resultDTOs, resultsToSave, race,
                id -> driverRepository.findById(id).orElse(null),
                id -> positionRepository.findById(id).orElse(null))) {
            return ResponseEntity.badRequest().body("El lote de resultados no es valido");
        }
        resultsToSave.forEach(result -> result.setId(null));

        try {
            List<Result> existingResults = this.resultRepository
                    .findByRaceId(resultDTOs.get(0).getRace().getId().intValue());

            if (!existingResults.isEmpty()) {
                this.resultRepository.deleteAll(existingResults);
                // Ejecutar los borrados antes de insertar filas con la misma clave única.
                this.resultRepository.flush();
            }

            resultRepository.saveAllAndFlush(resultsToSave);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving results race={}", race.getId(), ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Otro guardado simultáneo ha modificado esta carrera. Vuelve a intentarlo", ex);
        }

        return new ResponseEntity<>("Resultados guardados correctamente", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }

    /**
     * Delete results for a race.
     *
     * @param raceId The ID of the race whose results are deleted.
     */
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    public ResponseEntity<String> deleteResults(Integer raceId) {
        this.resultRepository.deleteByRaceId(raceId);

        return new ResponseEntity<>("Resultados borrados correctamente", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }

    private static String driverKey(DriverDTO driver, boolean allSeasons) {
        return driver.getName() + (allSeasons ? "" : "_" + driver.getSeason().getId());
    }

    private static String driverKey(formula.bollo.entity.Driver driver, boolean allSeasons) {
        return driver.getName() + (allSeasons ? "" : "_" + driver.getSeason().getId());
    }

    private static Score score(DriverPointsDTO entry) {
        return new Score(entry.getTotalPoints(), entry.getWins(), entry.getSeconds(),
                entry.getDriver().getName(), entry.getDriver().getId());
    }

    private static void rankDrivers(List<DriverPointsDTO> entries) {
        ChampionshipOrder.rank(entries, ResultService::score, DriverPointsDTO::setRank,
                entry -> !ChampionshipOrder.vacant(entry.getDriver().getName()));
    }

    /**
     * Calculate the difference position in the general classification.
     *
     * @param entries    the list of driver points.
     * @param raceId     last race id.
     * @param allSeasons whether drivers are merged across seasons.
     */
    private void getOverallPositionChanges(List<DriverPointsDTO> entries, int raceId, boolean allSeasons) {
        List<Result> lastResults = resultRepository.findByRaceId(raceId);
        List<Sprint> lastSprints = sprintRepository.findPublishedByRaceId(raceId);
        Map<String, DriverPointsDTO> previous = new HashMap<>();
        for (DriverPointsDTO entry : entries) {
            DriverPointsDTO copy = new DriverPointsDTO(entry.getDriver(), entry.getTotalPoints());
            copy.setWins(entry.getWins());
            copy.setSeconds(entry.getSeconds());
            previous.put(driverKey(entry.getDriver(), allSeasons), copy);
        }
        for (Result result : lastResults) {
            DriverPointsDTO entry = previous.get(driverKey(result.getDriver(), allSeasons));
            if (entry == null) continue;
            entry.setTotalPoints(entry.getTotalPoints() - ResultPoints.calculate(result));
            if (result.getPosition() != null) {
                if (result.getPosition().getPositionNumber() == 1) entry.setWins(entry.getWins() - 1);
                if (result.getPosition().getPositionNumber() == 2) entry.setSeconds(entry.getSeconds() - 1);
            }
        }
        for (Sprint sprint : lastSprints) {
            DriverPointsDTO entry = previous.get(driverKey(sprint.getDriver(), allSeasons));
            if (entry != null && sprint.getPosition() != null)
                entry.setTotalPoints(entry.getTotalPoints() - sprint.getPosition().getPoints());
        }
        List<DriverPointsDTO> ordered = previous.values().stream()
                .sorted(ChampionshipOrder.comparator(ResultService::score)).toList();
        rankDrivers(ordered);
        for (DriverPointsDTO entry : entries) {
            int change = previous.get(driverKey(entry.getDriver(), allSeasons)).getRank() - entry.getRank();
            entry.setPositionChange(change > 0 ? PositionChange.ADVANCED : change < 0 ? PositionChange.DROPPED : PositionChange.SAME);
            entry.setPositionChangeAmount(Math.abs(change));
        }
    }
}
