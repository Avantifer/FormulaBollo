package formula.bollo.service;

import static formula.bollo.service.FantasyPriceService.CALENDAR_ORDER;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import formula.bollo.entity.FantasyElection;
import formula.bollo.entity.Driver;
import formula.bollo.entity.Team;
import formula.bollo.entity.FantasyPointsDriver;
import formula.bollo.entity.FantasyPointsTeam;
import formula.bollo.entity.FantasyPriceDriver;
import formula.bollo.entity.FantasyPriceTeam;
import formula.bollo.entity.Race;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.mapper.FantasyPriceMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.FantasyClasificationDTO;
import formula.bollo.model.FantasyClasificationRaceDTO;
import formula.bollo.model.FantasyClasificationEntryDTO;
import formula.bollo.model.FantasyClasificationDriverPickDTO;
import formula.bollo.model.FantasyClasificationTeamPickDTO;
import formula.bollo.model.FantasyInfoDTO;
import formula.bollo.model.FantasyPriceDriverDTO;
import formula.bollo.model.FantasyPriceTeamDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.repository.RaceRepository;

@Service
public class FantasyService {
    private RaceRepository raceRepository;
    private FantasyElectionRepository fantasyElectionRepository;
    private FantasyPriceDriverRepository fantasyPriceDriverRepository;
    private FantasyPriceTeamRepository fantasyPriceTeamRepository;
    private FantasyPointsDriverRepository fantasyPointsDriverRepository;
    private FantasyPointsTeamRepository fantasyPointsTeamRepository;

    private FantasyPriceMapper fantasyPriceMapper;
    private AccountMapper accountMapper;
    private final DriverMapper driverMapper;
    private final TeamMapper teamMapper;

    public FantasyService(
            RaceRepository raceRepository,
            FantasyElectionRepository fantasyElectionRepository,
            FantasyPriceDriverRepository fantasyPriceDriverRepository,
            FantasyPriceTeamRepository fantasyPriceTeamRepository,
            FantasyPointsDriverRepository fantasyPointsDriverRepository,
            FantasyPointsTeamRepository fantasyPointsTeamRepository,
            FantasyPriceMapper fantasyPriceMapper,
            AccountMapper accountMapper,
            DriverMapper driverMapper,
            TeamMapper teamMapper) {
        this.raceRepository = raceRepository;
        this.fantasyElectionRepository = fantasyElectionRepository;
        this.fantasyPriceDriverRepository = fantasyPriceDriverRepository;
        this.fantasyPriceTeamRepository = fantasyPriceTeamRepository;
        this.fantasyPointsDriverRepository = fantasyPointsDriverRepository;
        this.fantasyPointsTeamRepository = fantasyPointsTeamRepository;
        this.fantasyPriceMapper = fantasyPriceMapper;
        this.accountMapper = accountMapper;
        this.driverMapper = driverMapper;
        this.teamMapper = teamMapper;
    }

    /** Carreras de la misma temporada que se corren antes que la dada, en orden de calendario. */
    private List<Race> racesBefore(Race race) {
        return raceRepository.findBySeason(race.getSeason().getNumber()).stream()
                .filter(other -> CALENDAR_ORDER.compare(other, race) < 0)
                .sorted(CALENDAR_ORDER)
                .toList();
    }

    /** Puntos y media hasta antes de la carrera; la variación es el cambio del precio frente a la carrera anterior. */
    private static FantasyInfoDTO fantasyInfo(int totalPoints, int finishedRaces, Integer previousPrice, int price) {
        FantasyInfoDTO info = new FantasyInfoDTO();
        info.setTotalPoints(totalPoints);
        info.setAveragePoints(finishedRaces != 0 ? Math.round(totalPoints * 10.0 / finishedRaces) / 10.0 : 0);
        if (previousPrice != null && previousPrice != 0)
            info.setDifferencePrice((price - previousPrice) / (double) previousPrice * 100);
        return info;
    }

    /**
     * Retrieves a list of all drivers' prices for a specific race, along with their
     * fantasy information,
     * such as total points, average points, and price difference.
     * 
     * @param raceId the ID of the race for which the drivers' fantasy prices and
     *               stats are fetched
     * @return a list of FantasyPriceDriverDTO containing drivers' prices, total
     *         points, average points and price change percentage
     */
    public List<FantasyPriceDriverDTO> getAllDriverPrices(Integer raceId) {
        List<FantasyPriceDriverDTO> fantasyPriceDriverDTOs = this.fantasyPriceMapper
                .convertFantasyPriceDriverToFantasyPriceDriverDTO(
                        this.fantasyPriceDriverRepository.findByRaceId(raceId));
        // Puntos y variación de precio se calculan con las carreras anteriores de la temporada, no con todas.
        List<Race> previousRaces = this.raceRepository.findById(raceId.longValue()).map(this::racesBefore)
                .orElse(List.of());
        int finishedRaces = (int) previousRaces.stream().filter(race -> race.getFinished() == 1).count();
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
            dto.setFantasyInfo(fantasyInfo(totalPoints.getOrDefault(driverId, 0), finishedRaces,
                    previousPrices.get(driverId), dto.getPrice()));
        }

        fantasyPriceDriverDTOs.sort(Comparator
                .comparingInt((FantasyPriceDriverDTO dto) -> dto.getFantasyInfo().getTotalPoints()).reversed());

        return fantasyPriceDriverDTOs;
    }

    /**
     * Retrieves a list of all teams' prices for a specific race, along with their
     * fantasy information,
     * such as total points, average points, and price difference.
     * 
     * @param raceId the ID of the race for which the teams' fantasy prices and
     *               stats are fetched
     * @return a list of FantasyPriceTeamDTO containing teams' prices, total points,
     *         average points and price change percentage
     */
    public List<FantasyPriceTeamDTO> getAllTeamPrices(Integer raceId) {
        List<FantasyPriceTeamDTO> fantasyPriceTeamDTOs = this.fantasyPriceMapper
                .convertFantasyPriceTeamToFantasyPriceTeamDTO(this.fantasyPriceTeamRepository.findByRaceId(raceId));
        // Puntos y variación de precio se calculan con las carreras anteriores de la temporada, no con todas.
        List<Race> previousRaces = this.raceRepository.findById(raceId.longValue()).map(this::racesBefore)
                .orElse(List.of());
        int finishedRaces = (int) previousRaces.stream().filter(race -> race.getFinished() == 1).count();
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
            dto.setFantasyInfo(fantasyInfo(totalPoints.getOrDefault(teamId, 0), finishedRaces,
                    previousPrices.get(teamId), dto.getPrice()));
        }

        fantasyPriceTeamDTOs.sort(Comparator
                .comparingInt((FantasyPriceTeamDTO dto) -> dto.getFantasyInfo().getTotalPoints()).reversed());

        return fantasyPriceTeamDTOs;
    }

    /**
     * Loads the season calendar and published elections in batches, including every pick's points.
     */
    public FantasyClasificationDTO getFantasyClasification(int numberSeason) {
        List<Race> races = this.raceRepository.findBySeason(numberSeason).stream().sorted(CALENDAR_ORDER).toList();
        List<FantasyClasificationRaceDTO> calendar = new ArrayList<>();
        Map<Long, Integer> raceOrder = new HashMap<>();
        for (Race race : races) {
            int order = calendar.size() + 1;
            calendar.add(new FantasyClasificationRaceDTO(race.getId(), race.getName(), order, race.getFinished() == 1));
            raceOrder.put(race.getId(), order);
        }

        List<Long> finishedRaceIds = races.stream().filter(race -> race.getFinished() == 1).map(Race::getId).toList();
        if (finishedRaceIds.isEmpty()) {
            return new FantasyClasificationDTO(numberSeason, calendar, List.of(), List.of(), List.of());
        }
        List<FantasyElection> elections = this.fantasyElectionRepository.findCompleteByRaceIds(finishedRaceIds);
        Map<FantasyPickKey, Integer> driverPoints = this.fantasyPointsDriverRepository.findByRaceIdIn(finishedRaceIds)
                .stream().collect(Collectors.toMap(
                        points -> new FantasyPickKey(points.getRace().getId(), points.getDriver().getId()),
                        FantasyPointsDriver::getPoints, Integer::sum));
        Map<FantasyPickKey, Integer> teamPoints = this.fantasyPointsTeamRepository.findByRaceIdIn(finishedRaceIds)
                .stream().collect(Collectors.toMap(
                        points -> new FantasyPickKey(points.getRace().getId(), points.getTeam().getId()),
                        FantasyPointsTeam::getPoints, Integer::sum));

        Map<Long, DriverDTO> drivers = new TreeMap<>();
        Map<Long, TeamDTO> teams = new TreeMap<>();
        List<FantasyClasificationEntryDTO> entries = new ArrayList<>();
        for (FantasyElection election : elections) {
            Long raceId = election.getRace().getId();
            List<FantasyClasificationDriverPickDTO> driverPicks = new ArrayList<>();
            for (Driver driver : List.of(election.getDriverOne(), election.getDriverTwo(), election.getDriverThree())) {
                drivers.computeIfAbsent(driver.getId(), id -> this.driverMapper.driverToDriverDTO(driver));
                driverPicks.add(new FantasyClasificationDriverPickDTO(driver.getId(),
                        driverPoints.getOrDefault(new FantasyPickKey(raceId, driver.getId()), 0)));
            }
            List<FantasyClasificationTeamPickDTO> teamPicks = new ArrayList<>();
            for (Team team : List.of(election.getTeamOne(), election.getTeamTwo())) {
                teams.computeIfAbsent(team.getId(), id -> this.teamMapper.teamToTeamDTO(team));
                teamPicks.add(new FantasyClasificationTeamPickDTO(team.getId(),
                        teamPoints.getOrDefault(new FantasyPickKey(raceId, team.getId()), 0)));
            }
            int points = driverPicks.stream().mapToInt(FantasyClasificationDriverPickDTO::getPoints).sum()
                    + teamPicks.stream().mapToInt(FantasyClasificationTeamPickDTO::getPoints).sum();
            entries.add(new FantasyClasificationEntryDTO(raceId, this.accountMapper.accountToAccountDTO(election.getAccount()),
                    points, driverPicks, teamPicks));
        }
        entries.sort(Comparator.comparingInt((FantasyClasificationEntryDTO entry) -> raceOrder.get(entry.getRaceId()))
                .thenComparing(Comparator.comparingInt(FantasyClasificationEntryDTO::getPoints).reversed())
                .thenComparing(entry -> entry.getAccount().getUsername()));
        return new FantasyClasificationDTO(numberSeason, calendar, new ArrayList<>(drivers.values()),
                new ArrayList<>(teams.values()), entries);
    }

    private record FantasyPickKey(Long raceId, Long pickId) { }

}
