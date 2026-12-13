package formula.bollo.service;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.cache.annotation.CacheEvict;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import formula.bollo.entity.FantasyPointsDriver;
import formula.bollo.entity.FantasyPointsTeam;
import formula.bollo.entity.FantasyPriceDriver;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.utils.Constants;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class FantasyPointsService {
    private final RaceService raceService;
    private FantasyPriceService fantasyPriceService;
    private ResultRepository resultRepository;
    private FantasyPointsDriverRepository fantasyPointsDriverRepository;
    private FantasyPointsTeamRepository fantasyPointsTeamRepository;

    public FantasyPointsService(
            ResultRepository resultRepository,
            FantasyPointsDriverRepository fantasyPointsDriverRepository,
            FantasyPointsTeamRepository fantasyPointsTeamRepository,
            FantasyPriceService fantasyPriceService,
            RaceService raceService) {
        this.raceService = raceService;
        this.fantasyPriceService = fantasyPriceService;
        this.resultRepository = resultRepository;
        this.fantasyPointsDriverRepository = fantasyPointsDriverRepository;
        this.fantasyPointsTeamRepository = fantasyPointsTeamRepository;
    }

    /**
     * Saves the fantasy points for both drivers and teams for a given race.
     *
     * @param raceId the ID of the race for which points need to be saved
     * @return a ResponseEntity containing a success message or error message.
     */
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveDriverTeamPoints(int raceId) {
        return saveDriverTeamPoints(raceId, this::createDriversPoints);
    }

    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveDriverTeamPoints(int raceId, Map<String, Integer> historical) {
        return saveDriverTeamPoints(raceId, results -> createDriversPoints(results, historical));
    }

    private ResponseEntity<String> saveDriverTeamPoints(int raceId,
            Function<List<Result>, List<FantasyPointsDriver>> createDrivers) {
        raceService.requireCurrentSeasonRace(raceId);
        List<Result> results = this.resultRepository.findByRaceId(raceId);
        fantasyPriceService.validateResults(results);
        List<FantasyPointsDriver> fantasyDriversPrevious = this.fantasyPointsDriverRepository.findByRaceId(raceId);

        List<FantasyPointsDriver> fantasyPointsDriver = createDrivers.apply(results);

        if (fantasyPointsDriver.isEmpty()) {
            log.error("Hubo un problema con los puntos para la carrera {}", raceId);
            return new ResponseEntity<>("Hubo un problema con los puntos. Contacte con el administrador",
                    Constants.HEADERS_TEXT_PLAIN, HttpStatusCode.valueOf(422));
        }

        List<FantasyPointsTeam> fantasyPointsTeams = this.createTeamsPoints(fantasyPointsDriver);
        List<FantasyPointsTeam> fantasyTeamsPrevious = this.fantasyPointsTeamRepository.findByRaceId(raceId);

        try {
            fantasyPointsDriverRepository.deleteAll(fantasyDriversPrevious);
            fantasyPointsTeamRepository.deleteAll(fantasyTeamsPrevious);
            // Flush both deletions before any IDENTITY insert can reuse their unique keys.
            fantasyPointsDriverRepository.flush();
            fantasyPointsTeamRepository.flush();
            fantasyPointsDriverRepository.saveAllAndFlush(fantasyPointsDriver);
            fantasyPointsTeamRepository.saveAllAndFlush(fantasyPointsTeams);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving Fantasy points race={}", raceId, ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Otro guardado simultáneo ha modificado los puntos. Vuelve a intentarlo", ex);
        }

        return new ResponseEntity<>("Puntos guardados correctamente", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }

    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public void deleteDriverTeamPoints(int raceId) {
        List<FantasyPointsDriver> driverPoints = fantasyPointsDriverRepository.findByRaceId(raceId);
        List<FantasyPointsTeam> teamPoints = fantasyPointsTeamRepository.findByRaceId(raceId);
        fantasyPointsDriverRepository.deleteAll(driverPoints);
        fantasyPointsTeamRepository.deleteAll(teamPoints);
        fantasyPointsDriverRepository.flush();
        fantasyPointsTeamRepository.flush();
    }

    /**
     * Creates a list of FantasyPointsDriver objects based on the provided list of
     * Result objects.
     * 
     * @param results A list of Result objects containing race and driver
     *                information.
     * @return A list of FantasyPointsDriver objects with calculated fantasy points
     *         for each driver in the results.
     */
    public List<FantasyPointsDriver> createDriversPoints(List<Result> results) {
        return createDriversPoints(results, race -> fantasyPriceService.pricesByDriver(race,
                results.stream().map(Result::getDriver).toList()));
    }

    public List<FantasyPointsDriver> createDriversPoints(List<Result> results, Map<String, Integer> historical) {
        return createDriversPoints(results, race -> fantasyPriceService.pricesByDriver(race,
                results.stream().map(Result::getDriver).toList(), historical));
    }

    private List<FantasyPointsDriver> createDriversPoints(List<Result> results,
            Function<Race, Map<Long, FantasyPriceDriver>> pricesByRace) {
        List<FantasyPointsDriver> fantasyPoints = new ArrayList<>();
        if (results.isEmpty())
            return fantasyPoints;
        Race race = results.getFirst().getRace();
        Map<Long, FantasyPriceDriver> prices = pricesByRace.apply(race);
        fantasyPriceService.requireDriverPrices(race, results.stream().filter(r -> r.getPosition() != null).map(Result::getDriver).toList(), prices);
        int sizeResults = results.stream().filter(result -> result.getPosition() != null).toList().size();

        for (Result result : results) {
            FantasyPointsDriver fantasyPoint = new FantasyPointsDriver();
            fantasyPoint.setDriver(result.getDriver());
            fantasyPoint.setRace(result.getRace());
            fantasyPoint.setPoints(this.calculatePoints(result, sizeResults, prices));
            fantasyPoints.add(fantasyPoint);
        }

        return fantasyPoints;
    }

    /**
     * Calculates the points for a driver based on the given result.
     *
     * @param result      The result of the race.
     * @param resultsSize The total number of results in the race.
     * @return The calculated points for the fantasy race.
     */
    private int calculatePoints(Result result, int resultsSize, Map<Long, FantasyPriceDriver> prices) {
        int points = 0;

        // Get the pole position gives 3 points
        if (result.getPole() == 1)
            points += 3;

        if (result.getPosition() == null)
            return points;

        // Get the fastest lap gives 1 point
        if (result.getFastlap() == 1)
            points += 1;

        boolean goodPosition = false;

        // Depends on the position gives points
        int positionNumber = result.getPosition().getPositionNumber();
        if (positionNumber >= 1 && positionNumber <= 10) {
            points += 11 - positionNumber;
            goodPosition = true;
        }

        FantasyPriceDriver fantasyPrice = prices.get(result.getDriver().getId());

        int priceDriver = fantasyPrice.getPrice();

        // Los precios se guardan en unidades monetarias, no en millones.
        if (priceDriver < Constants.FANTASY_BONUS_LOW_PRICE_LIMIT && goodPosition)
            points += 8;

        if (priceDriver <= Constants.FANTASY_BONUS_MEDIUM_PRICE_LIMIT && priceDriver >= Constants.FANTASY_BONUS_LOW_PRICE_LIMIT && goodPosition)
            points += 3;

        // Depends on the number of drivers finished the race gives points
        double multiplier = (resultsSize / 10.0) < 1 ? 1.2 : (resultsSize / 8.0);
        double pointsNotExact = points * multiplier;
        points = (int) Math.ceil(pointsNotExact);

        return points;
    }

    /**
     * Creates a list of FantasyPointsTeam objects based on the provided list of
     * FantasyPointsDriver objects.
     * 
     * @param driversPoints A list of FantasyPointsDriver objects containing
     *                      driver-specific fantasy points.
     * @return A list of FantasyPointsTeam objects with calculated total fantasy
     *         points for each team.
     */
    public List<FantasyPointsTeam> createTeamsPoints(List<FantasyPointsDriver> driversPoints) {
        if (driversPoints.isEmpty()) return List.of();
        Race race = driversPoints.get(0).getRace();

        return driversPoints.stream()
                .collect(Collectors.groupingBy(
                        fantasyPointsDriverDTO -> fantasyPointsDriverDTO.getDriver().getTeam().getId()))
                .entrySet()
                .stream()
                .map(entry -> {
                    List<FantasyPointsDriver> drivers = entry.getValue()
                            .stream()
                            .sorted(Comparator.comparingDouble(
                                    (FantasyPointsDriver driver) -> Objects.requireNonNullElse(driver.getPoints(), 0))
                                    .reversed())
                            .toList();

                    int maxPoints = drivers.get(0).getPoints();
                    int secondMaxPoints = drivers.size() > 1
                            ? Objects.requireNonNullElse(drivers.get(1).getPoints(), 0)
                            : 0;
                    int combinedPoints = (7 * maxPoints + 3 * secondMaxPoints + 5) / 10;

                    FantasyPointsTeam fantasyPointsTeam = new FantasyPointsTeam();
                    fantasyPointsTeam.setTeam(entry.getValue().getFirst().getDriver().getTeam());
                    fantasyPointsTeam.setPoints(combinedPoints);
                    fantasyPointsTeam.setRace(race);

                    return fantasyPointsTeam;
                })
                .sorted(Comparator.comparingInt(FantasyPointsTeam::getPoints).reversed())
                .toList();
    }
}
