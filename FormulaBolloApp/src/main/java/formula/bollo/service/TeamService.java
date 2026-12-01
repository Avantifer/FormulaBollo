package formula.bollo.service;

import formula.bollo.utils.StatsMerge;
import formula.bollo.utils.ResultPoints;

import formula.bollo.utils.ChampionshipOrder;
import formula.bollo.utils.ChampionshipOrder.Score;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Race;
import formula.bollo.entity.Result;
import formula.bollo.entity.Sprint;
import formula.bollo.entity.Team;
import formula.bollo.enums.PositionChange;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.model.DriverDTO;
import formula.bollo.model.DriverInfoDTO;
import formula.bollo.model.DriverPointsDTO;
import formula.bollo.model.RaceDTO;
import formula.bollo.model.ResultDTO;
import formula.bollo.model.ResultTeamDTO;
import formula.bollo.model.TeamDTO;
import formula.bollo.model.TeamInfoDTO;
import formula.bollo.model.TeamWithDriversDTO;
import formula.bollo.repository.ConstructorRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import formula.bollo.repository.TeamRepository;

@Service
public class TeamService {
    private ResultRepository resultRepository;
    private SprintRepository sprintRepository;
    private DriverRepository driverRepository;
    private ConstructorRepository constructorRepository;
    private TeamRepository teamRepository;

    private TeamMapper teamMapper;
    private DriverMapper driverMapper;
    private ResultMapper resultMapper;

    private DriverService driverService;

    public TeamService(
            ResultRepository resultRepository,
            SprintRepository sprintRepository,
            DriverRepository driverRepository,
            ConstructorRepository constructorRepository,
            TeamRepository teamRepository,
            TeamMapper teamMapper,
            DriverMapper driverMapper,
            ResultMapper resultMapper,
            DriverService driverService) {
        this.resultRepository = resultRepository;
        this.sprintRepository = sprintRepository;
        this.driverRepository = driverRepository;
        this.constructorRepository = constructorRepository;
        this.teamRepository = teamRepository;
        this.teamMapper = teamMapper;
        this.driverMapper = driverMapper;
        this.resultMapper = resultMapper;
        this.driverService = driverService;
    }

    /**
     * Gets a list of TeamWithDriversDTO objects based on a list of drivers.
     *
     * @param drivers The list of drivers to group by team and calculate points.
     * @return A sorted list of TeamWithDriversDTO objects.
     */
    public List<TeamWithDriversDTO> getTeamWithDriversDTO(List<Driver> drivers) {
        List<Long> driverIds = drivers.stream()
                .map(Driver::getId)
                .toList();

        List<Result> allResults = resultRepository.findByDriverIds(driverIds);
        List<Sprint> allSprints = sprintRepository.findByDriverIds(driverIds);

        Map<Long, List<Result>> resultsByDriver = allResults.stream()
                .collect(Collectors.groupingBy(result -> result.getDriver().getId()));
        Map<Long, List<Sprint>> sprintsByDriver = allSprints.stream()
                .collect(Collectors.groupingBy(sprint -> sprint.getDriver().getId()));

        List<TeamWithDriversDTO> teamWithDriversDTOs = drivers.stream()
                .collect(Collectors.groupingBy(Driver::getTeam))
                .entrySet().stream()
                .map(entry -> {
                    Team team = entry.getKey();
                    List<Driver> teamDrivers = entry.getValue();
                    int totalPoints = this.calculatePoints(teamDrivers, resultsByDriver, sprintsByDriver);

                    return this.assignTeamWithDrivers(teamDrivers, team, totalPoints, resultsByDriver, sprintsByDriver);
                })
                .sorted(ChampionshipOrder.comparator(TeamService::score))
                .toList();

        rankTeams(teamWithDriversDTOs);
        if (!allResults.isEmpty()) {
            Race latest = allResults.stream().map(Result::getRace)
                    .max(Comparator.comparing(Race::getDateStart, Comparator.nullsFirst(Comparator.naturalOrder()))
                            .thenComparing(Race::getId)).orElseThrow();
            this.getOverallTeamPositionChanges(teamWithDriversDTOs, latest.getId().intValue());
        }

        return teamWithDriversDTOs;
    }

    /**
     * Calculates total points for a list of team drivers.
     *
     * @param teamDrivers The list of team drivers.
     * @return The total points for the team.
     */
    private int calculatePoints(List<Driver> teamDrivers, Map<Long, List<Result>> resultsByDriver,
            Map<Long, List<Sprint>> sprintsByDriver) {
        return teamDrivers.stream()
                .mapToInt(driver -> {
                    int resultPoints = this.calculatePointsResults(driver, resultsByDriver);
                    int sprintPoints = this.calculatePointsSprints(driver, sprintsByDriver);
                    return resultPoints + sprintPoints;
                })
                .sum();
    }

    /**
     * Calculates total points for race results of a driver.
     *
     * @param driver The driver for whom points are calculated.
     * @return The total points for race results.
     */
    private int calculatePointsResults(Driver driver, Map<Long, List<Result>> resultsByDriver) {
        List<Result> results = resultsByDriver.getOrDefault(driver.getId(), Collections.emptyList());

        return results.stream()
                .mapToInt(ResultPoints::calculate)
                .sum();
    }

    /**
     * Calculates total points for sprint results of a driver.
     *
     * @param driver          The driver for whom points are calculated.
     * @param sprintsByDriver The map of sprints by driver.
     * @return The total points for sprint results.
     */
    private int calculatePointsSprints(Driver driver, Map<Long, List<Sprint>> sprintsByDriver) {
        List<Sprint> sprints = sprintsByDriver.getOrDefault(driver.getId(), Collections.emptyList());

        return sprints.stream()
                .filter(sprint -> sprint.getPosition() != null)
                .mapToInt(sprint -> sprint.getPosition().getPoints())
                .sum();
    }

    /**
     * Assigns a TeamWithDriversDTO object with team and driver information.
     *
     * @param teamDrivers The list of team drivers.
     * @param team        The team for which the DTO is created.
     * @param totalPoints The total points for the team.
     * @return The TeamWithDriversDTO object.
     */
    private TeamWithDriversDTO assignTeamWithDrivers(
            List<Driver> teamDrivers,
            Team team,
            int totalPoints,
            Map<Long, List<Result>> resultsByDriver,
            Map<Long, List<Sprint>> sprintsByDriver) {
        TeamWithDriversDTO teamWithDrivers = new TeamWithDriversDTO();
        teamWithDrivers.setTeam(teamMapper.teamToTeamDTO(team));
        teamWithDrivers.setTotalPoints(totalPoints);
        List<Result> teamResults = teamDrivers.stream()
                .flatMap(driver -> resultsByDriver.getOrDefault(driver.getId(), List.of()).stream()).toList();
        teamWithDrivers.setWins(ChampionshipOrder.finishes(teamResults, 1));
        teamWithDrivers.setSeconds(ChampionshipOrder.finishes(teamResults, 2));

        Driver driver1Entity = teamDrivers.get(0);
        int driver1Points = calculatePointsResults(driver1Entity, resultsByDriver)
                + calculatePointsSprints(driver1Entity, sprintsByDriver);
        DriverDTO driver1DTO = driverMapper.driverToDriverDTO(driver1Entity);
        DriverPointsDTO driver1PointsDTO = new DriverPointsDTO(driver1DTO, driver1Points);
        teamWithDrivers.setDriver1(driver1PointsDTO);

        if (teamDrivers.size() > 1) {
            Driver driver2Entity = teamDrivers.get(1);
            int driver2Points = calculatePointsResults(driver2Entity, resultsByDriver)
                    + calculatePointsSprints(driver2Entity, sprintsByDriver);
            DriverDTO driver2DTO = driverMapper.driverToDriverDTO(driver2Entity);
            DriverPointsDTO driver2PointsDTO = new DriverPointsDTO(driver2DTO, driver2Points);
            teamWithDrivers.setDriver2(driver2PointsDTO);
        }

        return teamWithDrivers;
    }

    /**
     * Retrieves all type of info by the team name
     *
     * @param teams list of the teams with the name filter
     */
    public TeamInfoDTO getAllInfoTeam(List<Team> teams) {
        if (teams.isEmpty())
            return null;

        List<Long> idsList = teams.stream().map(Team::getId).toList();
        int constructors = countConstructors(idsList).values().stream().mapToInt(Integer::intValue).sum();

        List<Driver> allDrivers = teams.stream()
                .flatMap(team -> this.driverRepository.findByTeamId(team.getId()).stream())
                .toList();

        DriverInfoDTO driverInfo = this.driverService.getAllInfoDriver(allDrivers);

        List<Result> results = driverInfo == null ? List.of() : this.resultRepository.findForTeamInfoByDriverIds(
                allDrivers.stream().map(Driver::getId).toList());
        return buildInfo(teams.getLast(), constructors, driverInfo, results);
    }

    /** One DTO per team, in input order, with all database reads performed in bulk. */
    public List<TeamInfoDTO> getAllInfoTeams(List<Team> teams) {
        if (teams.isEmpty())
            return List.of();

        List<Long> teamIds = teams.stream().map(Team::getId).toList();
        // Fetch seasons separately so joins cannot change the original team ordering.
        Map<Long, Team> loadedTeams = this.teamRepository.findWithSeasonByIdIn(teamIds).stream()
                .collect(Collectors.toMap(Team::getId, team -> team));
        Map<Long, Integer> constructors = countConstructors(teamIds);
        List<Driver> drivers = this.driverRepository.findByTeamIdIn(teamIds);
        List<Result> results = drivers.isEmpty() ? List.of() : this.resultRepository.findForTeamInfoByDriverIds(
                drivers.stream().map(Driver::getId).toList());
        Map<Long, DriverInfoDTO> driverInfoByTeam = this.driverService.getAllInfoDriversByTeam(drivers, results);
        Map<Long, List<Result>> resultsByTeam = results.stream()
                .collect(Collectors.groupingBy(result -> result.getDriver().getTeam().getId()));

        return teams.stream().map(team -> buildInfo(loadedTeams.get(team.getId()),
                constructors.getOrDefault(team.getId(), 0), driverInfoByTeam.get(team.getId()),
                resultsByTeam.getOrDefault(team.getId(), List.of()))).toList();
    }

    private Map<Long, Integer> countConstructors(List<Long> teamIds) {
        Map<Long, Integer> constructors = new HashMap<>();
        this.constructorRepository.countByTeam(teamIds).forEach(row ->
                constructors.put(((Number) row[0]).longValue(), ((Number) row[1]).intValue()));
        return constructors;
    }

    private TeamInfoDTO buildInfo(Team team, int constructors, DriverInfoDTO driverInfo, List<Result> results) {
        TeamDTO teamDTO = this.teamMapper.teamToTeamDTO(team);
        if (driverInfo == null)
            return new TeamInfoDTO(teamDTO, constructors);

        List<ResultTeamDTO> grouped = groupResultsByRace(
                this.resultMapper.convertResultsToResultsDTO(lastResults(results)));
        return new TeamInfoDTO(teamDTO, constructors, driverInfo, grouped.subList(0, Math.min(5, grouped.size())));
    }

    private record RaceTeam(Long raceId, Long teamId) { }

    private static RaceTeam raceTeam(Result result) {
        return new RaceTeam(result.getRace().getId(), result.getDriver().getTeam().getId());
    }

    private static List<Result> lastResults(List<Result> results) {
        Set<RaceTeam> finishedGroups = results.stream().filter(result -> result.getPosition() != null)
                .map(TeamService::raceTeam).collect(Collectors.toSet());
        // Include retirements only with a finisher in the same race and team.
        // The row limit spans all requested teams, before grouping into five races.
        return results.stream().filter(result -> finishedGroups.contains(raceTeam(result)))
                .sorted(Comparator.comparing((Result result) -> result.getRace().getDateStart())
                        .thenComparing(Result::getId).reversed())
                .limit(15).toList();
    }

    /**
     * Groups the results by race and calculates the total points, fast laps and
     * poles for each
     *
     * @param results a list of ResultDTO objects
     */
    private List<ResultTeamDTO> groupResultsByRace(List<ResultDTO> results) {
        return results.stream()
                .collect(Collectors.groupingBy(
                        result -> result.getRace().getId(),
                        Collectors.collectingAndThen(
                                Collectors.toList(),
                                groupedResults -> {
                                    ResultTeamDTO dto = new ResultTeamDTO();
                                    RaceDTO race = groupedResults.get(0).getRace();

                                    dto.setResults(groupedResults);
                                    dto.setRace(race);
                                    dto.setTotalPoints(
                                            groupedResults.stream()
                                                    .mapToInt(ResultPoints::calculate)
                                                    .sum());
                                    dto.setHasFastLap(
                                            groupedResults.stream()
                                                    .anyMatch(r -> r.getFastlap() == 1) ? 1 : 0);
                                    dto.setHasPole(
                                            groupedResults.stream()
                                                    .anyMatch(r -> r.getPole() == 1) ? 1 : 0);

                                    return dto;
                                })))
                .values()
                .stream()
                .sorted(Comparator.comparing(dto -> dto.getRace().getDateStart(), Comparator.reverseOrder()))
                .toList();
    }

    /**
     * Sums the statistics of duplicate teams based on their names in the provided
     * list of TeamInfoDTO objects.
     * 
     * @param teamsInfoDTO a list of TeamInfoDTO objects containing team statistics
     * @return a list of TeamInfoDTO objects with duplicate teams' statistics summed
     */
    public List<TeamInfoDTO> sumDuplicates(List<TeamInfoDTO> teamsInfoDTO) {
        Map<String, TeamInfoDTO> resultMap = new LinkedHashMap<>();

        for (TeamInfoDTO teamInfo : teamsInfoDTO) {
            String teamName = teamInfo.getTeam().getName();

            resultMap.merge(teamName, teamInfo, (existingTeamInfo, newTeamInfo) -> {
                // La media y las últimas carreras se calculan antes de sumar los contadores.
                existingTeamInfo.setAveragePosition(StatsMerge.weightedAverage(existingTeamInfo.getAveragePosition(),
                        existingTeamInfo.getRacesFinished(), newTeamInfo.getAveragePosition(),
                        newTeamInfo.getRacesFinished()));
                existingTeamInfo.setLast5Results(
                        latestRaces(existingTeamInfo.getLast5Results(), newTeamInfo.getLast5Results()));
                existingTeamInfo.setTeam(newTeamInfo.getTeam());
                existingTeamInfo.setPoles(existingTeamInfo.getPoles() + newTeamInfo.getPoles());
                existingTeamInfo.setFastlaps(existingTeamInfo.getFastlaps() + newTeamInfo.getFastlaps());
                existingTeamInfo.setRacesFinished(existingTeamInfo.getRacesFinished() + newTeamInfo.getRacesFinished());
                existingTeamInfo.setTotalPoints(existingTeamInfo.getTotalPoints() + newTeamInfo.getTotalPoints());
                existingTeamInfo.setConstructors(existingTeamInfo.getConstructors() + newTeamInfo.getConstructors());
                existingTeamInfo.setPenalties(existingTeamInfo.getPenalties() + newTeamInfo.getPenalties());
                existingTeamInfo.setBestPosition(
                        StatsMerge.bestPosition(existingTeamInfo.getBestPosition(), newTeamInfo.getBestPosition()));
                existingTeamInfo.setVictories(existingTeamInfo.getVictories() + newTeamInfo.getVictories());
                existingTeamInfo.setPodiums(existingTeamInfo.getPodiums() + newTeamInfo.getPodiums());

                return existingTeamInfo;
            });
        }

        return new ArrayList<>(resultMap.values());
    }

    /** Las 5 carreras más recientes de la unión de dos listas ya agrupadas por carrera (más reciente primero). */
    private static List<ResultTeamDTO> latestRaces(List<ResultTeamDTO> first, List<ResultTeamDTO> second) {
        List<ResultTeamDTO> all = new ArrayList<>();
        if (first != null)
            all.addAll(first);
        if (second != null)
            all.addAll(second);
        return all.stream()
                .sorted(Comparator.comparing((ResultTeamDTO race) -> race.getRace().getDateStart(),
                        Comparator.reverseOrder()))
                .limit(5)
                .toList();
    }

    /**
     * Calcula los cambios de posición de cada equipo en el ranking general tras una
     * carrera específica.
     *
     * @param currentTeamRanking la lista actual de equipos con sus pilotos.
     * @param raceId             el ID de la carrera.
     */
    public void getOverallTeamPositionChanges(List<TeamWithDriversDTO> currentTeamRanking, int raceId) {
        rankTeams(currentTeamRanking.stream().sorted(ChampionshipOrder.comparator(TeamService::score)).toList());
        List<Result> lastResults = resultRepository.findByRaceId(raceId);
        List<Sprint> lastSprints = sprintRepository.findByRaceId(raceId);

        Map<Long, Integer> pointsToReduce = new HashMap<>();
        lastResults.forEach(result -> {
            Long teamId = result.getDriver().getTeam().getId();
            int points = ResultPoints.calculate(result);
            pointsToReduce.merge(teamId, points, Integer::sum);
        });

        lastSprints.forEach(sprint -> {
            Long teamId = sprint.getDriver().getTeam().getId();
            int points = sprint.getPosition() != null ? sprint.getPosition().getPoints() : 0;
            pointsToReduce.merge(teamId, points, Integer::sum);
        });

        Map<Long, List<Result>> resultsByTeam = lastResults.stream()
                .collect(Collectors.groupingBy(result -> result.getDriver().getTeam().getId()));
        List<TeamWithDriversDTO> previousRanking = currentTeamRanking.stream().map(team -> {
            TeamWithDriversDTO copy = new TeamWithDriversDTO(team.getTeam(), team.getDriver1(), team.getDriver2(),
                    team.getTotalPoints() - pointsToReduce.getOrDefault(team.getTeam().getId(), 0), PositionChange.SAME, 0);
            List<Result> removed = resultsByTeam.getOrDefault(team.getTeam().getId(), List.of());
            copy.setWins(team.getWins() - ChampionshipOrder.finishes(removed, 1));
            copy.setSeconds(team.getSeconds() - ChampionshipOrder.finishes(removed, 2));
            return copy;
        }).sorted(ChampionshipOrder.comparator(TeamService::score)).toList();
        rankTeams(previousRanking);
        Map<Long, Integer> previousPositions = previousRanking.stream().collect(Collectors.toMap(
                team -> team.getTeam().getId(), TeamWithDriversDTO::getRank));
        for (TeamWithDriversDTO team : currentTeamRanking) {
            int change = previousPositions.get(team.getTeam().getId()) - team.getRank();
            team.setPositionChange(change > 0 ? PositionChange.ADVANCED : change < 0 ? PositionChange.DROPPED : PositionChange.SAME);
            team.setPositionChangeAmount(Math.abs(change));
        }
    }

    private static Score score(TeamWithDriversDTO entry) {
        return new Score(entry.getTotalPoints(), entry.getWins(), entry.getSeconds(),
                entry.getTeam().getName(), entry.getTeam().getId());
    }

    private static void rankTeams(List<TeamWithDriversDTO> entries) {
        ChampionshipOrder.rank(entries, TeamService::score, TeamWithDriversDTO::setRank, entry -> true);
    }
}
