package formula.bollo.service;

import static formula.bollo.service.FantasyPriceService.CALENDAR_ORDER;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import formula.bollo.entity.FantasyElection;
import formula.bollo.entity.Driver;
import formula.bollo.entity.Team;
import formula.bollo.entity.FantasyPointsDriver;
import formula.bollo.entity.FantasyPointsTeam;
import formula.bollo.entity.Race;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.FantasyClasificationDTO;
import formula.bollo.model.FantasyClasificationRaceDTO;
import formula.bollo.model.FantasyClasificationEntryDTO;
import formula.bollo.model.FantasyClasificationDriverPickDTO;
import formula.bollo.model.FantasyClasificationTeamPickDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.repository.FantasyPointsDriverRepository;
import formula.bollo.repository.FantasyPointsTeamRepository;
import formula.bollo.repository.RaceRepository;
import formula.bollo.utils.Constants;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class FantasyClasificationService {
    private RaceRepository raceRepository;
    private FantasyElectionRepository fantasyElectionRepository;
    private FantasyPointsDriverRepository fantasyPointsDriverRepository;
    private FantasyPointsTeamRepository fantasyPointsTeamRepository;

    private AccountMapper accountMapper;
    private final DriverMapper driverMapper;
    private final TeamMapper teamMapper;

    public FantasyClasificationService(
            RaceRepository raceRepository,
            FantasyElectionRepository fantasyElectionRepository,
            FantasyPointsDriverRepository fantasyPointsDriverRepository,
            FantasyPointsTeamRepository fantasyPointsTeamRepository,
            AccountMapper accountMapper,
            DriverMapper driverMapper,
            TeamMapper teamMapper) {
        this.raceRepository = raceRepository;
        this.fantasyElectionRepository = fantasyElectionRepository;
        this.fantasyPointsDriverRepository = fantasyPointsDriverRepository;
        this.fantasyPointsTeamRepository = fantasyPointsTeamRepository;
        this.accountMapper = accountMapper;
        this.driverMapper = driverMapper;
        this.teamMapper = teamMapper;
    }

    /**
     * Loads the season calendar and published elections in batches, including every pick's points.
     */
    @Cacheable(cacheNames = Constants.CACHE_STATS, sync = true)
    @Transactional(readOnly = true)
    public FantasyClasificationDTO getFantasyClasification(int numberSeason) {
        log.info("Coger la clasificacion completa del fantasy de la temporada {}", numberSeason);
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
