package formula.bollo.service;

import static formula.bollo.service.RaceService.CALENDAR_ORDER;

import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.cache.annotation.CacheEvict;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.function.Function;
import java.util.HashSet;
import java.util.Set;
import formula.bollo.model.AdminPricesDTO;
import formula.bollo.model.FantasyInfoDTO;
import formula.bollo.model.FantasyPriceDriverDTO;
import formula.bollo.model.FantasyPriceTeamDTO;
import formula.bollo.model.FantasyPointsDriverDTO;
import formula.bollo.model.FantasyPointsTeamDTO;
import formula.bollo.mapper.FantasyPriceMapper;
import formula.bollo.mapper.FantasyPointsMapper;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Team;
import formula.bollo.entity.FantasyPointsDriver;
import formula.bollo.entity.FantasyPointsTeam;
import formula.bollo.entity.FantasyPriceDriver;
import formula.bollo.entity.FantasyPriceTeam;
import formula.bollo.entity.Race;
import formula.bollo.entity.Season;
import formula.bollo.entity.Result;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.utils.Constants;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class FantasyPriceService {
    private final RaceService raceService;
    private RaceRepository raceRepository;
    private ResultRepository resultRepository;
    private FantasyPriceDriverRepository fantasyPriceDriverRepository;
    private FantasyPriceTeamRepository fantasyPriceTeamRepository;
    private FantasyPointsDriverRepository fantasyPointsDriverRepository;
    private FantasyPointsTeamRepository fantasyPointsTeamRepository;

    private FantasyPriceMapper fantasyPriceMapper;
    private final FantasyPointsMapper fantasyPointsMapper;

    public FantasyPriceService(
            RaceRepository raceRepository,
            ResultRepository resultRepository,
            FantasyPriceDriverRepository fantasyPriceDriverRepository,
            FantasyPriceTeamRepository fantasyPriceTeamRepository,
            FantasyPointsDriverRepository fantasyPointsDriverRepository,
            FantasyPointsTeamRepository fantasyPointsTeamRepository,
            FantasyPriceMapper fantasyPriceMapper,
            FantasyPointsMapper fantasyPointsMapper,
            RaceService raceService) {
        this.raceService = raceService;
        this.raceRepository = raceRepository;
        this.resultRepository = resultRepository;
        this.fantasyPriceDriverRepository = fantasyPriceDriverRepository;
        this.fantasyPriceTeamRepository = fantasyPriceTeamRepository;
        this.fantasyPointsDriverRepository = fantasyPointsDriverRepository;
        this.fantasyPointsTeamRepository = fantasyPointsTeamRepository;
        this.fantasyPriceMapper = fantasyPriceMapper;
        this.fantasyPointsMapper = fantasyPointsMapper;
    }

    @Transactional(readOnly = true)
    public List<FantasyPriceDriverDTO> getDriverPrices(Integer driverId) {
        return fantasyPriceMapper.convertFantasyPriceDriverToFantasyPriceDriverDTO(
                seasonHistory(fantasyPriceDriverRepository.findByDriverId(driverId),
                        FantasyPriceDriver::getRace, row -> row.getDriver().getSeason()));
    }

    @Transactional(readOnly = true)
    public List<FantasyPointsDriverDTO> getDriverPoints(Integer driverId) {
        return fantasyPointsMapper.convertFantasyPointsDriverToFantasyPointsDriverDTO(
                seasonHistory(fantasyPointsDriverRepository.findByDriverId(driverId),
                        FantasyPointsDriver::getRace, row -> row.getDriver().getSeason()));
    }

    @Transactional(readOnly = true)
    public List<FantasyPriceTeamDTO> getTeamPrice(Integer teamId) {
        return fantasyPriceMapper.convertFantasyPriceTeamToFantasyPriceTeamDTO(
                seasonHistory(fantasyPriceTeamRepository.findByTeamId(teamId),
                        FantasyPriceTeam::getRace, row -> row.getTeam().getSeason()));
    }

    @Transactional(readOnly = true)
    public List<FantasyPointsTeamDTO> getTeamPoints(Integer teamId) {
        return fantasyPointsMapper.convertFantasyPointsTeamToFantasyPointsTeamDTO(
                seasonHistory(fantasyPointsTeamRepository.findByTeamId(teamId),
                        FantasyPointsTeam::getRace, row -> row.getTeam().getSeason()));
    }

    private static <T> List<T> seasonHistory(List<T> rows, Function<T, Race> race,
            Function<T, Season> subjectSeason) {
        return rows.stream()
                .filter(row -> race.apply(row).getSeason().getId().equals(subjectSeason.apply(row).getId()))
                .sorted(Comparator.comparing(race, CALENDAR_ORDER))
                .toList();
    }

    /** Carreras de la misma temporada que se corren antes que la dada, en orden de calendario. */
    private List<Race> racesBefore(Race race) {
        return raceRepository.findBySeason(race.getSeason().getNumber()).stream()
                .filter(other -> CALENDAR_ORDER.compare(other, race) < 0)
                .sorted(CALENDAR_ORDER)
                .toList();
    }

    /** Puntos hasta antes de la carrera; la variación es el cambio del precio frente a la carrera anterior. */
    private static FantasyInfoDTO fantasyInfo(int totalPoints, Integer previousPrice, int price) {
        FantasyInfoDTO info = new FantasyInfoDTO();
        info.setTotalPoints(totalPoints);
        if (previousPrice != null && previousPrice != 0)
            info.setDifferencePrice((price - previousPrice) / (double) previousPrice * 100);
        return info;
    }

    /**
     * Retrieves a list of all drivers' prices for a specific race, along with their
     * fantasy information,
     * such as total points and price difference.
     * 
     * @param raceId the ID of the race for which the drivers' fantasy prices and
     *               stats are fetched
     * @return a list of FantasyPriceDriverDTO containing drivers' prices, total
     *         points and price change percentage
     */
    public List<FantasyPriceDriverDTO> getAllDriverPrices(Integer raceId) {
        List<FantasyPriceDriverDTO> fantasyPriceDriverDTOs = this.fantasyPriceMapper
                .convertFantasyPriceDriverToFantasyPriceDriverDTO(
                        this.fantasyPriceDriverRepository.findByRaceId(raceId));
        // Puntos y variación de precio se calculan con las carreras anteriores de la temporada, no con todas.
        List<Race> previousRaces = this.raceRepository.findById(raceId.longValue()).map(this::racesBefore)
                .orElse(List.of());
        List<Long> driverIds = fantasyPriceDriverDTOs.stream().map(dto -> dto.getDriver().getId()).toList();

        Map<Long, Integer> totalPoints = previousRaces.isEmpty() || driverIds.isEmpty() ? Map.of()
                : this.fantasyPointsDriverRepository
                        .findByDriverIdsAndRaceIds(driverIds, previousRaces.stream().map(Race::getId).toList())
                        .stream().collect(Collectors.groupingBy(points -> points.getDriver().getId(),
                                Collectors.summingInt(FantasyPointsDriver::getPoints)));
        Map<Long, Integer> previousPrices = previousRaces.isEmpty() ? Map.of()
                : this.fantasyPriceDriverRepository.findByRaceId(previousRaces.getLast().getId().intValue()).stream()
                        .collect(Collectors.toMap(price -> price.getDriver().getId(), FantasyPriceDriver::getPrice,
                                (first, second) -> first));

        for (FantasyPriceDriverDTO dto : fantasyPriceDriverDTOs) {
            Long driverId = dto.getDriver().getId();
            dto.setFantasyInfo(fantasyInfo(totalPoints.getOrDefault(driverId, 0),
                    previousPrices.get(driverId), dto.getPrice()));
        }

        fantasyPriceDriverDTOs.sort(Comparator
                .comparingInt((FantasyPriceDriverDTO dto) -> dto.getFantasyInfo().getTotalPoints()).reversed());

        return fantasyPriceDriverDTOs;
    }

    /**
     * Retrieves a list of all teams' prices for a specific race, along with their
     * fantasy information,
     * such as total points and price difference.
     * 
     * @param raceId the ID of the race for which the teams' fantasy prices and
     *               stats are fetched
     * @return a list of FantasyPriceTeamDTO containing teams' prices, total points,
     *         price change percentage
     */
    public List<FantasyPriceTeamDTO> getAllTeamPrices(Integer raceId) {
        List<FantasyPriceTeamDTO> fantasyPriceTeamDTOs = this.fantasyPriceMapper
                .convertFantasyPriceTeamToFantasyPriceTeamDTO(this.fantasyPriceTeamRepository.findByRaceId(raceId));
        // Puntos y variación de precio se calculan con las carreras anteriores de la temporada, no con todas.
        List<Race> previousRaces = this.raceRepository.findById(raceId.longValue()).map(this::racesBefore)
                .orElse(List.of());
        List<Long> teamIds = fantasyPriceTeamDTOs.stream().map(dto -> dto.getTeam().getId()).toList();

        Map<Long, Integer> totalPoints = previousRaces.isEmpty() || teamIds.isEmpty() ? Map.of()
                : this.fantasyPointsTeamRepository
                        .findByTeamIdsAndRaceIds(teamIds, previousRaces.stream().map(Race::getId).toList())
                        .stream().collect(Collectors.groupingBy(points -> points.getTeam().getId(),
                                Collectors.summingInt(FantasyPointsTeam::getPoints)));
        Map<Long, Integer> previousPrices = previousRaces.isEmpty() ? Map.of()
                : this.fantasyPriceTeamRepository.findByRaceId(previousRaces.getLast().getId().intValue()).stream()
                        .collect(Collectors.toMap(price -> price.getTeam().getId(), FantasyPriceTeam::getPrice,
                                (first, second) -> first));

        for (FantasyPriceTeamDTO dto : fantasyPriceTeamDTOs) {
            Long teamId = dto.getTeam().getId();
            dto.setFantasyInfo(fantasyInfo(totalPoints.getOrDefault(teamId, 0),
                    previousPrices.get(teamId), dto.getPrice()));
        }

        fantasyPriceTeamDTOs.sort(Comparator
                .comparingInt((FantasyPriceTeamDTO dto) -> dto.getFantasyInfo().getTotalPoints()).reversed());

        return fantasyPriceTeamDTOs;
    }

    public void validateResults(List<Result> results) {
        for (Result result : results) {
            if (result == null || result.getRace() == null || result.getRace().getId() == null
                    || result.getDriver() == null || result.getDriver().getId() == null
                    || result.getDriver().getTeam() == null || result.getDriver().getTeam().getId() == null
                    || !Objects.equals(results.getFirst().getRace().getId(), result.getRace().getId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Resultados incompletos para Fantasy");
            }
        }
    }

    public Map<Long, FantasyPriceDriver> pricesByDriver(Race race, List<Driver> drivers) {
        return pricesByDriver(race, drivers, fantasyPriceDriverRepository.findByRaceId(race.getId().intValue()),
                this::effectiveDriverHistory);
    }

    public Map<Long, FantasyPriceDriver> pricesByDriver(Race race, List<Driver> drivers, Map<String, Integer> historical) {
        return pricesByDriver(race, drivers, fantasyPriceDriverRepository.findByRaceId(race.getId().intValue()),
                event -> historical);
    }

    private Map<Long, FantasyPriceDriver> pricesByDriver(Race race, List<Driver> drivers, List<FantasyPriceDriver> stored,
            Function<Race, Map<String, Integer>> history) {
        Map<Long, FantasyPriceDriver> prices = new HashMap<>();
        for (FantasyPriceDriver price : stored) {
            if (price == null || price.getDriver() == null || price.getDriver().getId() == null
                    || price.getRace() == null || price.getRace().getId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Precios incompletos para Fantasy");
            }
            prices.putIfAbsent(price.getDriver().getId(), price);
        }
        Map<String, Integer> historical = history.apply(race);
        for (Driver driver : drivers) {
            Integer price = historical.get("id:" + driver.getId());
            if (price == null) price = historical.get("name:" + driver.getName());
            if (price != null) prices.putIfAbsent(driver.getId(), new FantasyPriceDriver(null, driver, race, price));
        }
        return prices;
    }

    @Transactional(readOnly = true)
    public Map<String, Integer> effectiveDriverHistory(int raceId) {
        return effectiveDriverHistory(raceService.requireCurrentSeasonRace(raceId));
    }

    @Transactional(readOnly = true)
    public Map<String, Integer> effectiveDriverHistory(Race race) {
        return effectiveHistory(race, fantasyPriceDriverRepository.findHistory(race.getSeason().getNumber()),
                FantasyPriceDriver::getRace, p -> p.getDriver().getId(),
                p -> p.getDriver().getName(), FantasyPriceDriver::getPrice);
    }

    /** Resolve once in calendar order, keeping same-season identity ahead of earlier-season names. */
    private static <T> Map<String, Integer> effectiveHistory(Race race, List<T> history,
            Function<T, Race> event, Function<T, Long> id, Function<T, String> name,
            Function<T, Integer> price) {
        int season = race.getSeason().getNumber();
        Map<String, Integer> effective = new HashMap<>();
        Set<List<Long>> seen = new HashSet<>();
        history.stream().filter(row -> event.apply(row).getSeason().getNumber() < season
                || (event.apply(row).getSeason().getNumber() == season
                    && CALENDAR_ORDER.compare(event.apply(row), race) <= 0))
                .filter(row -> seen.add(List.of(event.apply(row).getId(), id.apply(row))))
                .sorted(Comparator.comparing((T row) -> event.apply(row).getSeason().getNumber())
                        .thenComparing(event, CALENDAR_ORDER))
                .forEach(row -> effective.put(event.apply(row).getSeason().getNumber() == season
                        ? "id:" + id.apply(row) : "name:" + name.apply(row), price.apply(row)));
        return effective;
    }

    @Transactional(readOnly = true)
    public List<Driver> missingDriverPrices(int raceId) {
        Race race = raceService.requireCurrentSeasonRace(raceId);
        return missingDriverPrices(raceId, race, effectiveDriverHistory(race));
    }

    @Transactional(readOnly = true)
    public List<Driver> missingDriverPrices(int raceId, Map<String, Integer> historical) {
        Race race = raceService.requireCurrentSeasonRace(raceId);
        return missingDriverPrices(raceId, race, historical);
    }

    private List<Driver> missingDriverPrices(int raceId, Race race, Map<String, Integer> historical) {
        List<Driver> drivers = resultRepository.findByRaceId(raceId).stream()
                .map(Result::getDriver).distinct()
                .sorted(Comparator.comparing(Driver::getId)).toList();
        return missingDriverPrices(drivers, pricesByDriver(race, drivers, historical));
    }

    private List<Driver> missingDriverPrices(List<Driver> drivers, Map<Long, FantasyPriceDriver> prices) {
        return drivers.stream().filter(driver -> !prices.containsKey(driver.getId())).distinct().toList();
    }

    public void requireDriverPrices(Race race, List<Driver> drivers, Map<Long, FantasyPriceDriver> prices) {
        List<Driver> missing = missingDriverPrices(drivers, prices);
        if (missing.isEmpty()) return;
        log.error("Missing Fantasy prices race={} driverIds={}", race.getId(), missing.stream().map(Driver::getId).toList());
        throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Faltan precios para " + missing.stream().map(Driver::getName).collect(Collectors.joining(", "))
                        + " en la carrera " + race.getName());
    }

    @Transactional(readOnly = true)
    public AdminPricesDTO getAdminPrices(int raceId) {
        Race race = raceService.requireCurrentSeasonRace(raceId);
        int season = race.getSeason().getNumber();
        List<Driver> drivers = fantasyPriceDriverRepository.findSeasonDrivers(season);
        List<FantasyPriceDriver> driverStored = fantasyPriceDriverRepository.findByRaceId(raceId);
        Map<Long, FantasyPriceDriver> effective = pricesByDriver(race, drivers, driverStored, this::effectiveDriverHistory);
        Map<Long, Integer> stored = driverStored.stream()
                .collect(Collectors.toMap(p -> p.getDriver().getId(), FantasyPriceDriver::getPrice, (first, second) -> first));
        List<FantasyPriceTeam> teamHistory = fantasyPriceTeamRepository.findHistory(season);
        Map<String, Integer> teamEffective = effectiveHistory(race, teamHistory, FantasyPriceTeam::getRace,
                p -> p.getTeam().getId(), p -> p.getTeam().getName(), FantasyPriceTeam::getPrice);
        Map<Long, Integer> teamStored = fantasyPriceTeamRepository.findByRaceId(raceId).stream()
                .collect(Collectors.toMap(p -> p.getTeam().getId(), FantasyPriceTeam::getPrice, (first, second) -> first));
        return new AdminPricesDTO(drivers.stream().map(d -> new AdminPricesDTO.Entry(d.getId(), d.getName(),
                stored.get(d.getId()), effective.containsKey(d.getId()) ? effective.get(d.getId()).getPrice() : null)).toList(),
                fantasyPriceTeamRepository.findSeasonTeams(season).stream().map(t -> new AdminPricesDTO.Entry(
                        t.getId(), t.getName(), teamStored.get(t.getId()),
                        teamEffective.getOrDefault("id:" + t.getId(), teamEffective.get("name:" + t.getName())))).toList());
    }

    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveAdminPrices(int raceId, AdminPricesDTO.Update update) {
        Race race = raceService.requireCurrentSeasonRace(raceId);
        List<AdminPricesDTO.Price> drivers = update == null || update.drivers() == null ? List.of() : update.drivers();
        List<AdminPricesDTO.Price> teams = update == null || update.teams() == null ? List.of() : update.teams();
        if (drivers.isEmpty() && teams.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debes indicar algún precio");
        Map<Long, Driver> seasonDrivers = fantasyPriceDriverRepository.findSeasonDrivers(race.getSeason().getNumber())
                .stream().collect(Collectors.toMap(Driver::getId, Function.identity()));
        Map<Long, Team> seasonTeams = fantasyPriceTeamRepository.findSeasonTeams(race.getSeason().getNumber())
                .stream().collect(Collectors.toMap(Team::getId, Function.identity()));
        validateAdminPrices(drivers, seasonDrivers.keySet());
        validateAdminPrices(teams, seasonTeams.keySet());
        Map<Long, FantasyPriceDriver> storedDrivers = fantasyPriceDriverRepository.findByRaceId(raceId).stream()
                .collect(Collectors.toMap(p -> p.getDriver().getId(), Function.identity(), (first, second) -> first));
        Map<Long, FantasyPriceTeam> storedTeams = fantasyPriceTeamRepository.findByRaceId(raceId).stream()
                .collect(Collectors.toMap(p -> p.getTeam().getId(), Function.identity(), (first, second) -> first));
        try {
            fantasyPriceDriverRepository.saveAllAndFlush(drivers.stream().map(p -> {
                FantasyPriceDriver row = storedDrivers.getOrDefault(p.id(), new FantasyPriceDriver(null, seasonDrivers.get(p.id()), race, p.price().intValueExact()));
                if (row.getId() == null || row.getPrice() != p.price().intValueExact()) row.setManual(true);
                row.setPrice(p.price().intValueExact());
                return row;
            }).toList());
            fantasyPriceTeamRepository.saveAllAndFlush(teams.stream().map(p -> {
                FantasyPriceTeam row = storedTeams.getOrDefault(p.id(), new FantasyPriceTeam(null, seasonTeams.get(p.id()), race, p.price().intValueExact()));
                if (row.getId() == null || row.getPrice() != p.price().intValueExact()) row.setManual(true);
                row.setPrice(p.price().intValueExact());
                return row;
            }).toList());
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict saving admin Fantasy prices race={}", raceId, ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Otro guardado simultáneo ha modificado los precios. Vuelve a intentarlo", ex);
        }
        return new ResponseEntity<>("Precios guardados para " + race.getName(), Constants.HEADERS_TEXT_PLAIN, HttpStatus.OK);
    }

    private void validateAdminPrices(List<AdminPricesDTO.Price> prices, Set<Long> allowed) {
        Set<Long> seen = new HashSet<>();
        for (AdminPricesDTO.Price price : prices) {
            if (price == null || price.id() == null || !allowed.contains(price.id()) || !seen.add(price.id())
                    || price.price() == null || price.price().compareTo(BigDecimal.valueOf(Constants.FANTASY_MIN_PRICE)) < 0
                    || price.price().compareTo(BigDecimal.valueOf(Constants.FANTASY_MAX_PRICE)) > 0
                    || price.price().stripTrailingZeros().scale() > 0)
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Precios inválidos: usa ids de esta temporada sin repetir y precios enteros entre 1.000.000 y 30.000.000");
        }
    }

    private Map<Long, FantasyPointsDriver> pointsByDriver(Race race) {
        Map<Long, FantasyPointsDriver> points = new HashMap<>();
        for (FantasyPointsDriver point : fantasyPointsDriverRepository.findByRaceId(race.getId().intValue())) {
            if (point == null || point.getDriver() == null || point.getDriver().getId() == null
                    || point.getRace() == null || point.getRace().getId() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Puntos incompletos para Fantasy");
            }
            points.putIfAbsent(point.getDriver().getId(), point);
        }
        return points;
    }

    /** La carrera siguiente de la misma temporada según el calendario (fecha y luego id), no según el id. */
    private Optional<Race> nextRaceAfter(Race race) {
        return raceRepository.findBySeason(race.getSeason().getNumber()).stream()
                .filter(other -> CALENDAR_ORDER.compare(other, race) > 0)
                .min(CALENDAR_ORDER);
    }

    /**
     * Saves the fantasy prices for both drivers and teams for the next race based
     * on the current race results.
     *
     * @param raceId the ID of the current race to use for price calculations
     * @return a ResponseEntity containing a success message or error message.
     */
    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveDriverTeamPrices(int raceId) {
        return saveDriverTeamPrices(raceId, this::effectiveDriverHistory);
    }

    @CacheEvict(cacheNames = Constants.CACHE_STATS, allEntries = true)
    @Transactional
    public ResponseEntity<String> saveDriverTeamPrices(int raceId, Map<String, Integer> historical) {
        return saveDriverTeamPrices(raceId, race -> historical);
    }

    private ResponseEntity<String> saveDriverTeamPrices(int raceId, Function<Race, Map<String, Integer>> history) {
        Race race = raceService.requireCurrentSeasonRace(raceId);
        List<Result> results = this.resultRepository.findByRaceId(raceId);
        validateResults(results);
        Optional<Race> nextRace = nextRaceAfter(race);

        if (nextRace.isEmpty()) {
            // Tras la última carrera de la temporada no hay precios que calcular: no es un error.
            return new ResponseEntity<>("Era la última carrera de la temporada: no hay precios que calcular",
                    Constants.HEADERS_TEXT_PLAIN, HttpStatusCode.valueOf(200));
        }

        int nextRaceId = nextRace.get().getId().intValue();
        List<FantasyPriceDriver> fantasyDriversPrevious = this.fantasyPriceDriverRepository.findByRaceId(nextRaceId);
        List<FantasyPriceDriver> fantasyPricesDriver = this.createDriversPrices(results, nextRace.get(),
                results.isEmpty() ? Map.of() : history.apply(race));
        if (fantasyPricesDriver.isEmpty()) {
            log.error("Hubo un problema con los precios para la carrera {}", raceId);
            return new ResponseEntity<>("Debes guardar resultados y puntos antes de calcular precios para la carrera " + race.getName(),
                    Constants.HEADERS_TEXT_PLAIN, HttpStatusCode.valueOf(422));
        }

        List<FantasyPriceTeam> fantasyTeamPrevious = this.fantasyPriceTeamRepository.findByRaceId(nextRaceId);
        Set<Long> resultDrivers = results.stream().map(result -> result.getDriver().getId()).collect(Collectors.toSet());
        List<FantasyPriceTeam> fantasyPricesTeam = this.createTeamsPrices(fantasyPricesDriver.stream()
                .filter(price -> resultDrivers.contains(price.getDriver().getId())).toList(), nextRace.get());
        Set<Long> pricedTeams = fantasyPricesTeam.stream().map(p -> p.getTeam().getId()).collect(Collectors.toSet());
        Map<String, Integer> effectiveTeams = effectiveHistory(race,
                fantasyPriceTeamRepository.findHistory(race.getSeason().getNumber()), FantasyPriceTeam::getRace,
                p -> p.getTeam().getId(), p -> p.getTeam().getName(), FantasyPriceTeam::getPrice);
        fantasyPricesTeam = new ArrayList<>(fantasyPricesTeam);
        for (Team team : fantasyPriceTeamRepository.findSeasonTeams(race.getSeason().getNumber())) {
            if (pricedTeams.contains(team.getId())) continue;
            Integer price = effectiveTeams.getOrDefault("id:" + team.getId(), effectiveTeams.get("name:" + team.getName()));
            if (price == null) continue;
            fantasyPricesTeam.add(new FantasyPriceTeam(null, team, nextRace.get(), price));
        }

        Set<Long> manualDrivers = fantasyDriversPrevious.stream().filter(FantasyPriceDriver::isManual)
                .map(p -> p.getDriver().getId()).collect(Collectors.toSet());
        Set<Long> manualTeams = fantasyTeamPrevious.stream().filter(FantasyPriceTeam::isManual)
                .map(p -> p.getTeam().getId()).collect(Collectors.toSet());
        int kept = manualDrivers.size() + manualTeams.size();
        // Compute teams from the generated driver prices before excluding protected rows.
        fantasyPricesDriver = fantasyPricesDriver.stream().filter(p -> !manualDrivers.contains(p.getDriver().getId())).toList();
        fantasyPricesTeam = fantasyPricesTeam.stream().filter(p -> !manualTeams.contains(p.getTeam().getId())).toList();
        try {
            fantasyPriceDriverRepository.deleteAll(fantasyDriversPrevious.stream().filter(p -> !p.isManual()).toList());
            fantasyPriceTeamRepository.deleteAll(fantasyTeamPrevious.stream().filter(p -> !p.isManual()).toList());
            // Flush both deletions before any IDENTITY insert can reuse their unique keys.
            fantasyPriceDriverRepository.flush();
            fantasyPriceTeamRepository.flush();
            fantasyPriceDriverRepository.saveAllAndFlush(fantasyPricesDriver);
            fantasyPriceTeamRepository.saveAllAndFlush(fantasyPricesTeam);
        } catch (DataIntegrityViolationException | ConcurrencyFailureException ex) {
            log.warn("Conflict calculating Fantasy prices race={}", raceId, ex);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Otro guardado simultáneo ha modificado los precios. Vuelve a intentarlo", ex);
        }

        return new ResponseEntity<>("Precios guardados correctamente. Se han conservado " + kept + " precios manuales.", Constants.HEADERS_TEXT_PLAIN,
                HttpStatusCode.valueOf(200));
    }

    /**
     * Creates a list of FantasyPriceDriver objects based on the provided list of
     * race results and the next race.
     * 
     * @param results  A list of Result objects containing race and driver
     *                 information.
     * @param nextRace The next race for which the prices are being calculated.
     * @return A list of FantasyPriceDriver objects with calculated prices for each
     *         driver in the results.
     */
    public List<FantasyPriceDriver> createDriversPrices(List<Result> results, Race nextRace) {
        return createDriversPrices(results, nextRace,
                results.isEmpty() ? Map.of() : effectiveDriverHistory(results.getFirst().getRace()));
    }

    public List<FantasyPriceDriver> createDriversPrices(List<Result> results, Race nextRace, Map<String, Integer> historical) {
        List<FantasyPriceDriver> fantasydriverPrices = new ArrayList<>();
        if (results.isEmpty())
            return fantasydriverPrices;
        Race race = results.getFirst().getRace();
        List<Driver> drivers = new ArrayList<>(fantasyPriceDriverRepository.findSeasonDrivers(race.getSeason().getNumber()));
        // Also supports callers calculating a supplied subset of results.
        for (Result result : results) if (drivers.stream().noneMatch(d -> d.getId().equals(result.getDriver().getId()))) drivers.add(result.getDriver());
        Map<Long, FantasyPriceDriver> prices = pricesByDriver(race, drivers, historical);
        requireDriverPrices(race, results.stream().map(Result::getDriver).toList(), prices);
        Map<Long, FantasyPointsDriver> points = pointsByDriver(results.getFirst().getRace());
        if (results.stream().anyMatch(result -> !points.containsKey(result.getDriver().getId())))
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Debes guardar los puntos antes de calcular precios para la carrera " + race.getName());

        for (Result result : results) {
            FantasyPriceDriver fantasyPriceDriver = new FantasyPriceDriver();
            fantasyPriceDriver.setDriver(result.getDriver());
            fantasyPriceDriver.setRace(nextRace);
            fantasyPriceDriver.setPrice(this.calculateDriverPrice(result, prices, points));

            fantasydriverPrices.add(fantasyPriceDriver);
        }

        Set<Long> resultDrivers = results.stream().map(r -> r.getDriver().getId()).collect(Collectors.toSet());
        for (Driver driver : drivers) if (!resultDrivers.contains(driver.getId()) && prices.containsKey(driver.getId()))
            fantasydriverPrices.add(new FantasyPriceDriver(null, driver, nextRace, prices.get(driver.getId()).getPrice()));
        return fantasydriverPrices;
    }

    /**
     * Calculates and returns the new price for a driver based on the provided race
     * result.
     * 
     * @param result The race result containing information about the driver and the
     *               race.
     * @return The calculated new price for the driver after validating prices and points.
     */
    private int calculateDriverPrice(Result result, Map<Long, FantasyPriceDriver> prices,
            Map<Long, FantasyPointsDriver> pointsByDriver) {
        FantasyPriceDriver fantasyPrice = prices.get(result.getDriver().getId());

        int price = fantasyPrice.getPrice();

        FantasyPointsDriver fantasyPoint = pointsByDriver.get(result.getDriver().getId());

        // Calcular el nuevo precio
        double points = fantasyPoint.getPoints();

        if (price >= Constants.FANTASY_DROP_TIER_1_PRICE && points < 7) {
            price = adjustPriceForReduction(price);
        } else if (price >= Constants.FANTASY_DROP_TIER_2_PRICE && points < 5) {
            price = adjustPriceForReduction(price);
        } else if (price >= Constants.FANTASY_DROP_TIER_3_PRICE && points <= 3) {
            price = adjustPriceForReduction(price);
        } else if (price >= Constants.FANTASY_DROP_TIER_4_PRICE && points <= 1) {
            price = adjustPriceForReduction(price);
        } else if (price >= Constants.FANTASY_MIN_PRICE && points < 1) {
            price = adjustPriceForReduction(price);
        } else {
            price += (int) ((points / 5.0) * Constants.FANTASY_PRICE_RISE_PER_FIVE_POINTS);
        }

        // Si el nuevo precio es menor que 1, el precio es 1; si es mayor que 30, el
        // precio es 30
        if (price <= Constants.FANTASY_MIN_PRICE) {
            price = Constants.FANTASY_MIN_PRICE;
        }
        if (price >= Constants.FANTASY_MAX_PRICE) {
            price = Constants.FANTASY_MAX_PRICE;
        }

        return price;
    }

    /**
     * Adjusts the given price based on specific price groups and their
     * corresponding multipliers.
     * 
     * @param newPrice The price to be adjusted based on price groups and
     *                 multipliers.
     * @return The adjusted price as an integer.
     */
    private int adjustPriceForReduction(int newPrice) {
        final double PRICE_MULTIPLIER_1 = 0.95;
        final double PRICE_MULTIPLIER_2 = 0.90;
        final double PRICE_MULTIPLIER_3 = 0.87;

        if (newPrice >= Constants.FANTASY_DROP_MULTIPLIER_GROUP_1_PRICE) {
            return applyMultiplier(newPrice, PRICE_MULTIPLIER_1);
        }

        if (newPrice >= Constants.FANTASY_DROP_MULTIPLIER_GROUP_2_PRICE) {
            return applyMultiplier(newPrice, PRICE_MULTIPLIER_2);
        }

        return applyMultiplier(newPrice, PRICE_MULTIPLIER_3);
    }

    /**
     * Applies a multiplier to the provided price and returns the result as an
     * integer.
     * 
     * @param price      The price to which the multiplier will be applied.
     * @param multiplier The multiplier to be applied to the price.
     * @return The result of the multiplication converted to an integer.
     */
    private int applyMultiplier(int price, double multiplier) {
        return (int) (price * multiplier);
    }

    /**
     * Creates a list of FantasyPriceTeam objects based on the provided list of
     * FantasyPriceDriver objects and the next race.
     * 
     * @param driversPrices A list of FantasyPriceDriver objects containing
     *                      driver-specific prices.
     * @param nextRace      The next race for which the prices are being calculated.
     * @return A list of FantasyPriceTeam objects with calculated total prices for
     *         each team.
     */
    public List<FantasyPriceTeam> createTeamsPrices(List<FantasyPriceDriver> driversPrices, Race nextRace) {
        return driversPrices.stream()
                .collect(Collectors.groupingBy(
                        fantasyPriceDriverDTO -> fantasyPriceDriverDTO.getDriver().getTeam().getId()))
                .entrySet()
                .stream()
                .map(entry -> {
                    List<FantasyPriceDriver> drivers = entry.getValue()
                            .stream()
                            .sorted(Comparator.comparingDouble(FantasyPriceDriver::getPrice).reversed())
                            .toList();

                    double maxPrice = drivers.get(0).getPrice();
                    double secondMaxPrice = drivers.size() > 1 ? drivers.get(1).getPrice() : 0;

                    double combinedPrice = (0.7 * maxPrice) + (0.3 * secondMaxPrice);

                    FantasyPriceTeam fantasyPriceTeam = new FantasyPriceTeam();
                    fantasyPriceTeam.setTeam(entry.getValue().getFirst().getDriver().getTeam());
                    fantasyPriceTeam.setPrice((int) Math.round(combinedPrice));
                    fantasyPriceTeam.setRace(nextRace);

                    return fantasyPriceTeam;
                })
                .sorted(Comparator.comparingDouble(FantasyPriceTeam::getPrice))
                .toList();
    }
}
