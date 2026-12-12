package formula.bollo.service;

import java.util.Comparator;
import java.util.HashMap;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.transaction.annotation.Transactional;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Result;
import formula.bollo.entity.Sprint;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.model.DriverTeamHistoryDTO;
import formula.bollo.model.DriverInfoDTO;
import formula.bollo.repository.*;
import formula.bollo.utils.PrincipalDriver;
import formula.bollo.utils.Constants;

@Service
public class DriverService {

    private ResultRepository resultRepository;
    private ChampionshipRepository championshipRepository;
    private PenaltyRepository penaltyRepository;
    private SprintRepository sprintRepository;

    private DriverMapper driverMapper;
    private ResultMapper resultMapper;

    private ResultService resultService;
    private final DriverRepository driverRepository;

    public DriverService(
            ResultRepository resultRepository,
            ChampionshipRepository championshipRepository,
            PenaltyRepository penaltyRepository,
            SprintRepository sprintRepository,
            DriverMapper driverMapper,
            ResultMapper resultMapper,
            ResultService resultService,
            DriverRepository driverRepository) {
        this.resultRepository = resultRepository;
        this.championshipRepository = championshipRepository;
        this.penaltyRepository = penaltyRepository;
        this.sprintRepository = sprintRepository;
        this.driverMapper = driverMapper;
        this.resultMapper = resultMapper;
        this.resultService = resultService;
        this.driverRepository = driverRepository;
    }

    @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
    @Transactional(readOnly = true)
    public DriverInfoDTO getInfoDriverByName(int season, String canonicalName) {
        List<Driver> drivers = season == 0 ? driverRepository.findByName(canonicalName)
                : driverRepository.findByNameAndSeason(season, canonicalName);
        return getAllInfoDriver(drivers);
    }

    /**
     * Retrieves all type of info by the driver name
     *
     * @param drivers list of the drivers with the name filter
     */
    public DriverInfoDTO getAllInfoDriver(List<Driver> drivers) {
        if (drivers.isEmpty())
            return null;

        List<Long> listOfIds = drivers.stream().map(Driver::getId).toList();
        return buildInfo(drivers,
                this.resultRepository.findWithRaceAndPositionByDriverIds(listOfIds),
                this.sprintRepository.findByDriverIds(listOfIds),
                this.penaltyRepository.findByDriverIds(listOfIds),
                this.championshipRepository.findByDriverIds(listOfIds));
    }

    public List<DriverTeamHistoryDTO> getTeamHistory(List<Driver> drivers) {
        if (drivers.isEmpty())
            return List.of();

        List<Driver> ordered = drivers.stream()
                .sorted(Comparator.comparingInt((Driver driver) -> driver.getSeason().getNumber())
                        .thenComparing(Driver::getId))
                .toList();
        return this.driverMapper.convertDriversToTeamHistoryDTO(ordered);
    }

    /** Resultados, sprints y sanciones de varios pilotos, indexados por id de piloto. */
    record Rows(Map<Long, List<Result>> resultsById, Map<Long, List<Sprint>> sprintsById,
            Map<Long, Integer> penaltiesById) {
        List<Result> results(List<Driver> drivers) {
            return drivers.stream().flatMap(driver -> resultsById.getOrDefault(driver.getId(), List.of()).stream())
                    .toList();
        }

        List<Sprint> sprints(List<Driver> drivers) {
            return drivers.stream().flatMap(driver -> sprintsById.getOrDefault(driver.getId(), List.of()).stream())
                    .toList();
        }

        int penalties(List<Driver> drivers) {
            return drivers.stream().mapToInt(driver -> penaltiesById.getOrDefault(driver.getId(), 0)).sum();
        }
    }

    /** Carga en 3 consultas lo que necesitan los contadores de todos los pilotos. */
    Rows loadRows(List<Driver> drivers) {
        if (drivers.isEmpty())
            return new Rows(Map.of(), Map.of(), Map.of());

        List<Long> ids = drivers.stream().map(Driver::getId).toList();
        return new Rows(
                this.resultRepository.findWithRaceAndPositionByDriverIds(ids).stream()
                        .filter(result -> result.getRace().getFinished() == 1)
                        .collect(Collectors.groupingBy(result -> result.getDriver().getId())),
                this.sprintRepository.findWithPositionByDriverIds(ids).stream()
                        .collect(Collectors.groupingBy(sprint -> sprint.getDriver().getId())),
                toCounts(this.penaltyRepository.countByDriver(ids)));
    }

    /** Los contadores de la ficha para un grupo de registros: un piloto por nombre o un equipo. */
    DriverInfoDTO counters(List<Driver> drivers, Rows rows) {
        return counters(drivers, rows.results(drivers), rows.sprints(drivers), rows.penalties(drivers));
    }

    DriverInfoDTO counters(List<Driver> drivers, List<Result> results, List<Sprint> sprints, int penalties) {
        Driver driver = drivers.stream()
                .min(PrincipalDriver.order((Driver candidate) -> candidate.getSeason().getNumber(), Driver::getId))
                .orElseThrow();

        List<Result> finished = results.stream().filter(result -> result.getPosition() != null).toList();
        IntSummaryStatistics positions = finished.stream()
                .mapToInt(result -> result.getPosition().getPositionNumber()).summaryStatistics();

        int poles = (int) results.stream().filter(result -> result.getPole() == 1).count();
        int fastlaps = (int) results.stream().filter(result -> result.getFastlap() == 1).count();
        int podiums = (int) finished.stream().filter(result -> result.getPosition().getPositionNumber() <= 3).count();
        int victories = (int) finished.stream().filter(result -> result.getPosition().getPositionNumber() == 1).count();
        // La base devolvía AVG con 4 decimales; se mantiene el mismo formato.
        Double averagePosition = finished.isEmpty() ? null : Math.round(positions.getAverage() * 10000d) / 10000d;

        DriverInfoDTO info = new DriverInfoDTO();
        info.setDriver(driverMapper.driverToDriverDTO(driver));
        info.setPoles(poles);
        info.setFastlaps(fastlaps);
        info.setRacesFinished(finished.size());
        info.setTotalPoints(resultService.sumPoints(results, sprints));
        info.setPenalties(penalties);
        info.setVictories(victories);
        info.setPodiums(podiums);
        info.setAveragePosition(averagePosition);
        return info;
    }

    /** La ficha completa: los contadores más campeonatos, mejor posición y últimas 5 carreras. */
    DriverInfoDTO buildInfo(List<Driver> drivers, List<Result> results, List<Sprint> sprints,
            int penalties, int championships) {
        DriverInfoDTO info = counters(drivers, results, sprints, penalties);
        List<Result> finished = results.stream().filter(result -> result.getPosition() != null).toList();
        List<Result> last5 = finished.stream()
                .sorted(Comparator.comparing((Result result) -> result.getRace().getDateStart())
                        .thenComparing(Result::getId).reversed())
                .limit(5)
                .toList();

        info.setChampionships(championships);
        info.setBestPosition(finished.stream()
                .map(result -> result.getPosition().getPositionNumber()).min(Integer::compare).orElse(null));
        info.setLast5Results(this.resultMapper.convertResultsToResultsDTO(last5));
        return info;
    }

    private static Map<Long, Integer> toCounts(List<Object[]> rows) {
        Map<Long, Integer> counts = new HashMap<>();
        rows.forEach(row -> counts.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue()));
        return counts;
    }
}
