package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;

import formula.bollo.controller.DriverController;
import formula.bollo.entity.*;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.repository.*;

class PrincipalDriverSelectionTest {
    final ResultRepository results = mock(ResultRepository.class);
    final SprintRepository sprints = mock(SprintRepository.class);
    final PenaltyRepository penalties = mock(PenaltyRepository.class);
    final ChampionshipRepository championships = mock(ChampionshipRepository.class);
    final DriverMapper mapper = Mappers.getMapper(DriverMapper.class);
    final ResultService points = new ResultService(results, sprints, mock(ResultMapper.class), mapper,
            mock(RaceRepository.class), mock(DriverRepository.class), mock(PositionRepository.class));
    final DriverService service = new DriverService(results, championships, penalties, sprints,
            mapper, mock(ResultMapper.class), points);

    @ParameterizedTest
    @CsvSource({"5,8", "4,4", "0,0", "1,0"})
    void principalAndPointsAreIndependentOfDriverAndResultInsertionOrder(int kickRaces, int ferrariRaces) {
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        Driver third = driver(63, 3, "Alpine");
        for (List<Driver> order : List.of(List.of(kick, ferrari, third), List.of(third, ferrari, kick),
                List.of(ferrari, kick, third), List.of(kick, third, ferrari))) {
            List<Result> races = races(kick, kickRaces);
            races.addAll(races(ferrari, ferrariRaces));
            Collections.reverse(races);
            when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(races);
            var info = service.getAllInfoDriver(order);
            assertThat(info.getDriver().getId()).isEqualTo(45);
            assertThat(info.getRacesFinished()).isEqualTo(kickRaces + ferrariRaces);
            assertThat(info.getTotalPoints()).isEqualTo(25 * (kickRaces + ferrariRaces));

            // Represent the former zero-point seeds as unclassified results.
            List<Result> standings = new ArrayList<>();
            order.forEach(driver -> standings.add(new Result(driver.getId(), race(driver, 0), driver, null, 0, 0)));
            standings.addAll(races);
            // Sprint points must be summed but must not choose the principal record.
            List<Sprint> sprintRows = List.of(new Sprint(1L, race(ferrari, 1), ferrari,
                    new SprintPosition(1L, 1, 8)));
            when(results.findBySeason(3)).thenReturn(standings);
            when(sprints.findBySeason(3)).thenReturn(sprintRows);
            var ranking = points.getTotalResultsPerDriver(3, null);
            assertThat(ranking).hasSize(1);
            assertThat(ranking.getFirst().getDriver().getId()).isEqualTo(45);
            assertThat(ranking.getFirst().getTotalPoints()).isEqualTo(25 * (kickRaces + ferrariRaces) + 8);
        }
    }

    @Test
    void firstRecordRemainsPrincipalWithAbandonmentsAndSprints() {
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        List<Result> races = races(kick, 2);
        races.forEach(result -> result.setPosition(null));
        races.addAll(races(ferrari, 1));
        when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(races);
        when(sprints.findByDriverIds(anyList())).thenReturn(List.of(
                new Sprint(1L, race(ferrari, 1), ferrari, new SprintPosition(1L, 1, 8))));
        var info = service.getAllInfoDriver(List.of(ferrari, kick));
        assertThat(info.getDriver().getId()).isEqualTo(45);
        assertThat(info.getRacesFinished()).isEqualTo(1);
        assertThat(info.getTotalPoints()).isEqualTo(33);
        when(results.findBySeasonAndDrivers(3, List.of(62L, 45L))).thenReturn(races);
        assertThat(points.getTotalResultsSpecificPerDriver(3, List.of(62L, 45L))
                .getFirst().getDriver().getId()).isEqualTo(45);
    }

    @Test
    void infoEndpointUsesLatestSeasonForNullAndZeroAndAggregatesAllRecords() {
        Driver older = driver(1, 2, "Alpine");
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        var repository = mock(DriverRepository.class);
        var controller = new DriverController(repository, mapper, service);
        List<Result> all = races(older, 22);
        all.addAll(races(kick, 5));
        all.addAll(races(ferrari, 8));
        when(repository.findByName("Robe")).thenReturn(List.of(ferrari, kick, older));
        when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(all);
        for (Integer season : new Integer[] {null, 0}) {
            var info = controller.getinfoDriverByName(season, "Robe");
            assertThat(info.getDriver().getId()).isEqualTo(45);
            assertThat(info.getTotalPoints()).isEqualTo(35 * 25);
        }
        when(repository.findByNameAndSeason(3, "Robe")).thenReturn(List.of(ferrari, kick));
        when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(all.subList(22, 35));
        assertThat(controller.getinfoDriverByName(3, "Robe").getDriver().getId()).isEqualTo(45);
    }

    @Test
    void singleRecordAndUnknownName() {
        Driver only = driver(1, 1, "Ferrari");
        assertThat(service.getAllInfoDriver(List.of(only)).getDriver().getId()).isEqualTo(1);
        when(results.findBySeason(1)).thenReturn(races(only, 1));
        assertThat(points.getTotalResultsPerDriver(1, null))
                .singleElement().satisfies(point -> {
                    assertThat(point.getDriver().getId()).isEqualTo(1);
                    assertThat(point.getTotalPoints()).isEqualTo(25);
                });
        var repository = mock(DriverRepository.class);
        var controller = new DriverController(repository, mapper, service);
        assertThat(controller.getinfoDriverByName(3, "Unknown")).isNull();
        assertThat(controller.getinfoDriverByName(0, "Unknown")).isNull();
        assertThat(service.getAllInfoDriver(List.of())).isNull();
        assertThat(service.getTeamHistory(List.of())).isEmpty();
        when(results.findBySeason(1)).thenReturn(List.of());
        assertThat(points.getTotalResultsPerDriver(1, null)).isEmpty();
    }

    @Test
    void historyOrdersSeasonsThenIdsWithoutReadingResults() {
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        Driver older = driver(70, 2, "Alpine");
        var history = service.getTeamHistory(List.of(ferrari, older, kick));
        assertThat(history).extracting(entry -> entry.getTeam().getName())
                .containsExactly("Alpine", "Kick Sauber", "Ferrari");
        verifyNoInteractions(results);
    }

    @Test
    void mergedOverviewUsesTheSamePrincipalAsTheProfileRegardlessOfPointsAndOrder() {
        Driver older = driver(1, 2, "Alpine");
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        for (List<Driver> order : List.of(List.of(older, kick, ferrari), List.of(ferrari, kick, older),
                List.of(kick, ferrari, older))) {
            when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(List.of());
            var infos = order.stream().map(driver -> {
                var info = service.getAllInfoDriver(List.of(driver));
                info.setTotalPoints(driver == ferrari ? 200 : 10);
                return info;
            }).toList();
            var merged = service.sumDuplicates(infos).getFirst();
            assertThat(merged.getDriver()).isEqualTo(service.getAllInfoDriver(order).getDriver());
            assertThat(merged.getDriver().getTeam().getName()).isEqualTo("Kick Sauber");
            assertThat(merged.getTotalPoints()).isEqualTo(220);
        }
    }

    @Test
    void mergedAverageMatchesTheProfileWithoutRoundingPartialAveragesTwice() {
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        List<Result> all = races(kick, 1);
        List<Result> later = races(ferrari, 6);
        later.subList(0, 4).forEach(result -> result.setPosition(new Position(2L, 2, 18)));
        all.addAll(later);
        when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(all);
        var profile = service.getAllInfoDriver(List.of(kick, ferrari));
        when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(all.subList(0, 1), later);
        var merged = service.sumDuplicates(List.of(service.getAllInfoDriver(List.of(kick)),
                service.getAllInfoDriver(List.of(ferrari)))).getFirst();
        assertThat(merged.getAveragePosition()).isEqualTo(profile.getAveragePosition()).isEqualTo(1.5714);
    }

    @Test
    void totalPerDriverUsesTheLatestSeasonThenTheLowestIdAcrossSeasons() {
        Driver oldest = driver(1, 1, "Alpine");
        Driver older = driver(10, 2, "McLaren");
        Driver kick = driver(45, 3, "Kick Sauber");
        Driver ferrari = driver(62, 3, "Ferrari");
        for (List<Driver> order : List.of(List.of(oldest, older, kick, ferrari),
                List.of(ferrari, kick, older, oldest), List.of(kick, oldest, ferrari, older))) {
            List<Result> all = new ArrayList<>();
            order.forEach(driver -> all.addAll(races(driver, driver == ferrari ? 2 : 1)));
            when(results.findAll()).thenReturn(all);
            when(results.findWithRaceAndPositionByDriverIds(anyList())).thenReturn(all);
            var ranking = points.getTotalResultsPerDriver(0, null);
            assertThat(ranking).singleElement().satisfies(entry -> {
                assertThat(entry.getDriver()).isEqualTo(service.getAllInfoDriver(order).getDriver());
                assertThat(entry.getDriver().getId()).isEqualTo(45);
                assertThat(entry.getTotalPoints()).isEqualTo(125);
            });
        }
    }

    private Driver driver(long id, int number, String team) {
        Season season = new Season((long) number, "Season " + number, number, 2023 + number);
        return new Driver(id, "Robe", 7, "driver.png", season,
                new Team(id, team, "car.png", "logo.png", season));
    }

    private Race race(Driver driver, int number) {
        return new Race((long) number, "Race " + number, "", "",
                LocalDateTime.of(2026, 1, 1, 12, 0).plusDays(number), driver.getSeason(), 1);
    }

    private List<Result> races(Driver driver, int count) {
        List<Result> rows = new ArrayList<>();
        for (int index = 1; index <= count; index++) {
            rows.add(new Result((long) index, race(driver, index), driver, new Position(1L, 1, 25), 0, 0));
        }
        return rows;
    }
}
