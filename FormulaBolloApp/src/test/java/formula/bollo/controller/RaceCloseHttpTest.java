package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.cache.CacheManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.jpa.repository.support.SimpleJpaRepository;
import org.springframework.http.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.*;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.config.ResponseStatusExceptionHandler;
import formula.bollo.entity.*;
import formula.bollo.model.*;
import formula.bollo.repository.FantasyPriceDriverRepository;
import formula.bollo.repository.FantasyPriceTeamRepository;
import formula.bollo.repository.ResultRepository;
import formula.bollo.service.*;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:race-close-http;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
    "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
    "spring.jpa.open-in-view=false", "jwt.secret=race-close-http-test-secret-at-least-32-bytes",
    "spring.mail.host=localhost", "spring.mail.username=race-test@example.com",
    "fantasy.election.enabled=false"
})
@AutoConfigureMockMvc(addFilters = false)
@Execution(ExecutionMode.SAME_THREAD)
class RaceCloseHttpTest {
    // Deliberately NO test @Transactional: requests must commit/roll back themselves.
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired CacheManager caches;
    @Autowired RaceCloseService closeService;
    @MockitoSpyBean ResultService results;
    @MockitoSpyBean RaceService races;
    @MockitoSpyBean FantasyPointsService fantasy;
    @MockitoSpyBean FantasyPriceService fantasyPrices;
    @MockitoSpyBean CacheNotifier notifier;
    @MockitoSpyBean FantasyPriceDriverRepository driverPrices;
    @MockitoSpyBean FantasyPriceTeamRepository teamPrices;
    @MockitoSpyBean ResultRepository resultRows;

    private static final List<String> TABLES = List.of("race", "result", "fantasy_points_driver",
            "fantasy_points_team", "fantasy_price_driver", "fantasy_price_team");
    private Race race;
    private Race next;
    private Race later;
    private Driver ana;
    private Driver bea;
    private Position winner;
    private Position second;
    private TransactionTemplate fresh;

    // A wire contract independent of any future production close DTO/method, so it compiles today.
    record CloseBody(RaceDTO race, List<ResultDTO> results) { }

    @BeforeEach
    void seedCommittedData() {
        fresh = new TransactionTemplate(manager);
        fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        fresh.executeWithoutResult(tx -> {
            Season season = persist(new Season(null, "Close season", Constants.ACTUAL_SEASON, 2026));
            Team team = persist(new Team(null, "Real team", "car", "logo", season));
            ana = persist(new Driver(null, "Ana", 1, "ana", season, team));
            bea = persist(new Driver(null, "Bea", 2, "bea", season, team));
            race = persist(new Race(null, "GP", "flag", "circuit",
                    LocalDateTime.of(2026, 5, 1, 12, 0), season, 0));
            next = persist(new Race(null, "Next", "flag", "circuit", race.getDateStart().plusDays(7), season, 0));
            later = persist(new Race(null, "Later", "flag", "circuit", race.getDateStart().plusDays(14), season, 0));
            winner = persist(new Position(null, 1, 25));
            second = persist(new Position(null, 2, 18));
            persist(new Result(null, race, ana, second, 0, 0));
            persist(new Result(null, race, bea, winner, 1, 1));
            persist(new FantasyPointsDriver(null, ana, race, 99));
            persist(new FantasyPointsDriver(null, bea, race, 98));
            persist(new FantasyPointsTeam(null, team, race, 97));
            persist(new FantasyPriceDriver(null, ana, race, 25_000_000));
            persist(new FantasyPriceDriver(null, bea, race, 25_000_000));
            persist(new FantasyPriceDriver(null, ana, next, 31_000_000));
            persist(new FantasyPriceDriver(null, bea, next, 32_000_000));
            persist(new FantasyPriceTeam(null, team, next, 33_000_000));
            persist(new Cache("general_cache", 40));
        });
        caches.getCache(Constants.CACHE_STATS).put("close-sentinel", "old statistics");
        clearInvocations(results, races, fantasy, fantasyPrices, notifier, driverPrices, teamPrices);
    }

    @AfterEach
    void cleanCommittedData() {
        // Do not leave fault injection active during cleanup or the following test.
        reset(results, races, fantasy, fantasyPrices, notifier, driverPrices, teamPrices, resultRows);
        fresh.executeWithoutResult(tx -> {
            for (String table : List.of("fantasy_price_team", "fantasy_price_driver", "fantasy_points_team",
                    "fantasy_points_driver", "penalty", "sprint", "result", "race", "driver", "team",
                    "penalty_severity", "sprint_position", "position", "season", "cache")) {
                jdbc.update("delete from " + table);
            }
        });
        caches.getCache(Constants.CACHE_STATS).clear();
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }

    private CloseBody body() {
        SeasonDTO season = new SeasonDTO(race.getSeason().getId(), "Stale season", Constants.ACTUAL_SEASON, "2026");
        RaceDTO submitted = new RaceDTO(race.getId(), "GP", "new flag", "new circuit",
                race.getDateStart().plusHours(2), season, 0); // Server must force finished=1.
        // Same identities as the DB, but intentionally stale fields and a WRONG team association.
        DriverDTO first = new DriverDTO(ana.getId(), "Stale Ana", 99, "stale", season, null);
        DriverDTO runnerUp = new DriverDTO(bea.getId(), "Stale Bea", 98, "stale", season, null);
        List<ResultDTO> batch = new ArrayList<>(List.of(
                new ResultDTO(null, copy(submitted), first, new PositionDTO(winner.getId(), 1, 0), 1, 1),
                new ResultDTO(null, copy(submitted), runnerUp, new PositionDTO(second.getId(), 2, 0), 0, 0)));
        return new CloseBody(submitted, batch);
    }

    private RaceDTO copy(RaceDTO value) {
        return json.readValue(json.writeValueAsString(value), RaceDTO.class);
    }

    @Test
    void closingWithStaleMetadataPreservesStoredNameAndImagesAndEditsDate() throws Exception {
        CloseBody request = body();
        request.race().setName("Nombre obsoleto");

        assertThat(close(request).getResponse().getStatus()).isEqualTo(200);

        fresh.executeWithoutResult(tx -> {
            Race stored = em.find(Race.class, race.getId());
            assertAll(
                    () -> assertThat(stored.getName()).isEqualTo(race.getName()),
                    () -> assertThat(stored.getFlagImage()).isEqualTo(race.getFlagImage()),
                    () -> assertThat(stored.getCircuitImage()).isEqualTo(race.getCircuitImage()),
                    () -> assertThat(stored.getDateStart()).isEqualTo(request.race().getDateStart()),
                    () -> assertThat(stored.getFinished()).isEqualTo(1));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void changingStoredDateRejectsAnOldAdminResultsVersion(boolean emptyResults) throws Exception {
        if (emptyResults) fresh.executeWithoutResult(tx -> jdbc.update("delete from result where race_id=?", race.getId()));
        CloseBody request = body();
        String oldVersion = mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("X-Results-Version");
        RaceDTO updated = copy(request.race());
        updated.setDateStart(race.getDateStart().plusDays(1));
        assertThat(races.saveRace(updated).getStatusCode().value()).isEqualTo(200);
        var before = snapshot();

        mvc.perform(put("/races/close").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Results-Version", oldVersion).content(json.writeValueAsString(request)))
                .andExpect(status().isConflict());

        assertThat(snapshot()).isEqualTo(before);
        fresh.executeWithoutResult(tx -> assertThat(em.find(Race.class, race.getId()).getDateStart())
                .isEqualTo(updated.getDateStart()));
    }

    @Test
    void successfulCloseReturnsTheVersionOfTheNextGetDespiteDatabaseDatePrecision() throws Exception {
        CloseBody request = body();
        request.race().setDateStart(request.race().getDateStart().withNano(123456789));

        var response = close(request).getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        String version = response.getHeader("X-Results-Version");
        assertThat(version).isNotBlank();
        assertThat(mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("X-Results-Version"))
                .isEqualTo(version);
    }

    @Test
    void subsecondDateChangesDoNotInvalidateResultsOrSprintVersions() throws Exception {
        String version = mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andReturn().getResponse().getHeader("X-Results-Version");
        String sprintVersion = mvc.perform(get("/sprints/race").param("raceId", race.getId().toString()))
                .andReturn().getResponse().getHeader("X-Results-Version");
        fresh.executeWithoutResult(tx -> em.find(Race.class, race.getId())
                .setDateStart(race.getDateStart().withNano(999999000)));
        assertThat(mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andReturn().getResponse().getHeader("X-Results-Version")).isEqualTo(version);
        fresh.executeWithoutResult(tx -> em.find(Race.class, race.getId()).setDateStart(race.getDateStart().plusDays(1)));
        assertThat(mvc.perform(get("/sprints/race").param("raceId", race.getId().toString()))
                .andReturn().getResponse().getHeader("X-Results-Version")).isEqualTo(sprintVersion);
    }

    @Test
    void closingAndReopeningEvictsStandingsForTheSeasonAndAllSeasons() throws Exception {
        fresh.executeWithoutResult(tx -> persist(new Sprint(null, em.find(Race.class, race.getId()),
                em.find(Driver.class, ana.getId()), persist(new SprintPosition(null, 1, 8)))));
        var initial = results.getTotalResultsPerDriver(Constants.ACTUAL_SEASON);
        var initialAll = results.getTotalResultsPerDriver(0);
        assertThat(initial).isEmpty();
        assertThat(initialAll).isEmpty();
        assertThat(results.getTotalResultsPerDriver(Constants.ACTUAL_SEASON)).isSameAs(initial);
        assertThat(results.getTotalResultsPerDriver(0)).isSameAs(initialAll);

        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        var closed = results.getTotalResultsPerDriver(Constants.ACTUAL_SEASON);
        var closedAll = results.getTotalResultsPerDriver(0);
        assertThat(closed).isNotSameAs(initial).extracting(DriverPointsDTO::getTotalPoints).containsExactly(34, 18);
        assertThat(closedAll).isNotSameAs(initialAll).extracting(DriverPointsDTO::getTotalPoints).containsExactly(34, 18);

        assertThat(deleteResults(race.getId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(results.getTotalResultsPerDriver(Constants.ACTUAL_SEASON)).isNotSameAs(closed).isEmpty();
        assertThat(results.getTotalResultsPerDriver(0)).isNotSameAs(closedAll).isEmpty();
        mvc.perform(get("/sprints/race").param("raceId", race.getId().toString()))
                .andExpect(status().isOk());
        fresh.executeWithoutResult(tx -> assertThat(jdbc.queryForObject("select count(*) from sprint where race_id=?",
                Integer.class, race.getId())).isEqualTo(1));
    }

    @Test
    void closingCalculatesFantasyAndLoadsEachPriceHistoryOnce() throws Exception {
        var response = close(body()).getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                "Carrera cerrada correctamente. Precios guardados correctamente. Se han conservado 0 precios manuales.");
        verify(fantasy).saveDriverTeamPoints(eq(race.getId().intValue()), anyMap());
        verify(fantasyPrices).saveDriverTeamPrices(eq(race.getId().intValue()), anyMap());
        assertAll(
                () -> verify(driverPrices, times(1)).findHistory(anyInt()),
                () -> verify(teamPrices, times(1)).findHistory(anyInt()));
    }

    @Test
    void closingPreservesFantasyPointsAndNextPricesUsingPreviousSeasonPriceByName() throws Exception {
        fresh.executeWithoutResult(tx -> {
            jdbc.update("delete from fantasy_price_driver where race_id=? and driver_id=?", race.getId(), bea.getId());
            Season previous = persist(new Season(null, "Previous", Constants.ACTUAL_SEASON - 1, 2025));
            Team previousTeam = persist(new Team(null, "Real team", "car", "logo", previous));
            Driver previousBea = persist(new Driver(null, "Bea", 2, "bea", previous, previousTeam));
            Race previousRace = persist(new Race(null, "Previous GP", "flag", "circuit",
                    race.getDateStart().minusYears(1), previous, 1));
            // Same name, different identity; Bea's next-race price (32M) must not supply the current price.
            persist(new FantasyPriceDriver(null, previousBea, previousRace, 8_000_000));
        });

        var response = close(body()).getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                "Carrera cerrada correctamente. Precios guardados correctamente. Se han conservado 0 precios manuales.");
        fresh.executeWithoutResult(tx -> {
            assertThat(em.find(Race.class, race.getId()).getFinished()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from fantasy_price_driver where race_id=? and driver_id=?",
                    Integer.class, race.getId(), bea.getId())).isZero();
            assertThat(jdbc.queryForList("""
                    select d.name, p.points from fantasy_points_driver p join driver d on d.id=p.driver_id
                    where p.race_id=? order by d.name
                    """, race.getId())).extracting(row -> row.get("name"), row -> row.get("points"))
                    .containsExactly(tuple("Ana", 17), tuple("Bea", 21));
            assertThat(jdbc.queryForList("""
                    select t.name, p.points from fantasy_points_team p join team t on t.id=p.team_id
                    where p.race_id=? order by t.name
                    """, race.getId())).extracting(row -> row.get("name"), row -> row.get("points"))
                    .containsExactly(tuple("Real team", 20));
            assertThat(jdbc.queryForList("""
                    select d.name, p.price from fantasy_price_driver p join driver d on d.id=p.driver_id
                    where p.race_id=? order by d.name
                    """, next.getId())).extracting(row -> row.get("name"), row -> row.get("price"))
                    .containsExactly(tuple("Ana", 28_400_000), tuple("Bea", 12_200_000));
            assertThat(jdbc.queryForList("""
                    select t.name, p.price from fantasy_price_team p join team t on t.id=p.team_id
                    where p.race_id=? order by t.name
                    """, next.getId())).extracting(row -> row.get("name"), row -> row.get("price"))
                    .containsExactly(tuple("Real team", 23_540_000));
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closingAcceptsResultsWithOrWithoutReadOnlyPoints(boolean withPoints) throws Exception {
        var request = json.readTree(json.writeValueAsString(body()));
        for (var row : request.get("results")) {
            var result = (tools.jackson.databind.node.ObjectNode) row;
            if (withPoints) result.put("points", 999999);
            else result.remove("points");
        }
        String version = mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andReturn().getResponse().getHeader("X-Results-Version");
        mvc.perform(put("/races/close").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Results-Version", version).content(json.writeValueAsString(request)))
                .andExpect(status().isOk());
        mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[0].points").value(26))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$[1].points").value(18));
    }

    @Test
    void closingFinishedRaceWithMovedDateRollsBackAllChanges() throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        var before = snapshot();
        CloseBody request = body();
        request.race().setDateStart(request.race().getDateStart().plusDays(1));
        request.race().setName("Moved GP");
        request.results().getFirst().setPole(0);

        var response = close(request).getResponse();

        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(409),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("reabrir"),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @Test
    void closingFinishedRaceWithStoredDateSucceeds() throws Exception {
        CloseBody request = body();
        assertThat(close(request).getResponse().getStatus()).isEqualTo(200);

        assertThat(close(request).getResponse().getStatus()).isEqualTo(200);

        fresh.executeWithoutResult(tx -> {
            Race stored = em.find(Race.class, race.getId());
            assertThat(stored.getFinished()).isEqualTo(1);
            assertThat(stored.getDateStart()).isEqualTo(request.race().getDateStart());
        });
    }

    @Test
    void reopeningThenClosingWithNewDatePersistsIt() throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        assertThat(deleteResults(race.getId()).getResponse().getStatus()).isEqualTo(200);
        CloseBody request = body();
        request.race().setDateStart(request.race().getDateStart().plusDays(1));

        assertThat(close(request).getResponse().getStatus()).isEqualTo(200);

        fresh.executeWithoutResult(tx -> {
            Race stored = em.find(Race.class, race.getId());
            assertThat(stored.getFinished()).isEqualTo(1);
            assertThat(stored.getDateStart()).isEqualTo(request.race().getDateStart());
            assertThat(resultRows.findByRaceId(race.getId().intValue())).hasSize(2);
        });
    }

    @Test
    void closingCannotMoveValidatedResultsToAClientSuppliedSeasonNumber() throws Exception {
        Season other = fresh.execute(tx -> persist(new Season(null, "Other season", Constants.ACTUAL_SEASON + 1, 2027)));
        CloseBody request = body();
        request.race().getSeason().setNumber(other.getNumber());

        assertThat(close(request).getResponse().getStatus()).isEqualTo(200);

        fresh.executeWithoutResult(tx -> {
            Race stored = em.find(Race.class, race.getId());
            assertThat(stored.getSeason().getId()).isEqualTo(race.getSeason().getId());
            assertThat(stored.getFinished()).isEqualTo(1);
            assertThat(resultRows.findByRaceId(race.getId().intValue())).allSatisfy(row ->
                    assertThat(row.getDriver().getSeason().getId()).isEqualTo(stored.getSeason().getId()));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"duplicate number", "other season driver"})
    void closingRejectsForgedReferencesBeforeReplacingStoredResults(String invalid) throws Exception {
        CloseBody request = body();
        if (invalid.equals("duplicate number")) {
            Position alias = fresh.execute(tx -> persist(new Position(null, 1, 25)));
            request.results().getLast().setPosition(new PositionDTO(alias.getId(), 2, 0));
        } else {
            Driver outsider = fresh.execute(tx -> {
                Season other = persist(new Season(null, "Other season", Constants.ACTUAL_SEASON + 1, 2027));
                return persist(new Driver(null, "Other", 3, "", other, null));
            });
            request.results().getLast().getDriver().setId(outsider.getId());
        }
        assertFailure(request, 400, "El lote de resultados no es valido");
    }

    private MvcResult close(CloseBody body) throws Exception {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        return mvc.perform(put("/races/close").contentType(MediaType.APPLICATION_JSON)
                .header("X-Results-Version", mvc.perform(get("/results/raceByPilots").param("raceId", race.getId().toString()))
                        .andReturn().getResponse().getHeader("X-Results-Version"))
                .content(json.writeValueAsString(body))).andReturn();
    }

    private Map<String, List<Map<String, Object>>> snapshot() {
        return fresh.execute(tx -> {
            Map<String, List<Map<String, Object>>> state = new LinkedHashMap<>();
            for (String table : TABLES) state.put(table, jdbc.queryForList("select * from " + table + " order by id"));
            return state;
        });
    }

    private MvcResult deleteResults(long raceId) throws Exception {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        return mvc.perform(delete("/results/delete").param("raceId", Long.toString(raceId))
                .contentType(MediaType.APPLICATION_JSON)).andReturn();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void deleteResultsClearsResultsAndFantasyPointsAndReopensRace(boolean closed) throws Exception {
        if (closed) assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        fresh.executeWithoutResult(tx -> {
            if (!closed) {
                jdbc.update("delete from fantasy_points_driver where race_id=?", race.getId());
                jdbc.update("delete from fantasy_points_team where race_id=?", race.getId());
            }
            Team team = em.find(Driver.class, ana.getId()).getTeam();
            persist(new FantasyPriceTeam(null, team, em.find(Race.class, race.getId()), 24_000_000));
            persist(new Result(null, next, ana, winner, 0, 0));
            persist(new FantasyPointsDriver(null, ana, next, 50));
            persist(new FantasyPointsTeam(null, team, next, 60));
            SprintPosition position = persist(new SprintPosition(null, 1, 8));
            persist(new Sprint(null, race, ana, position));
        });
        var before = snapshot();
        var sprints = fresh.execute(tx -> jdbc.queryForList("select * from sprint order by id"));
        var response = deleteResults(race.getId()).getResponse();
        var after = snapshot();
        var afterSprints = fresh.execute(tx -> jdbc.queryForList("select * from sprint order by id"));
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(200),
                () -> assertThat(response.getContentType()).startsWith("text/plain"),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("Resultados borrados correctamente"),
                () -> fresh.executeWithoutResult(tx ->
                        assertThat(em.find(Race.class, race.getId()).getFinished()).isZero()),
                () -> List.of("result", "fantasy_points_driver", "fantasy_points_team").forEach(table -> {
                    assertThat(after.get(table).stream().filter(row -> Objects.equals(row.get("RACE_ID"), race.getId())))
                            .as("deleted target rows in %s", table).isEmpty();
                    assertThat(after.get(table).stream().filter(row -> !Objects.equals(row.get("RACE_ID"), race.getId())).toList())
                            .as("other races in %s", table)
                            .isEqualTo(before.get(table).stream().filter(row -> !Objects.equals(row.get("RACE_ID"), race.getId())).toList());
                }),
                () -> List.of("fantasy_price_driver", "fantasy_price_team").forEach(table ->
                        assertThat(after.get(table).stream().filter(row -> Objects.equals(row.get("RACE_ID"), race.getId())).toList())
                                .as("target prices in %s", table)
                                .isEqualTo(before.get(table).stream().filter(row -> Objects.equals(row.get("RACE_ID"), race.getId())).toList())),
                () -> assertThat(afterSprints).isEqualTo(sprints),
                () -> assertThat(after.get("race").stream().filter(row -> !Objects.equals(row.get("ID"), race.getId())).toList())
                        .isEqualTo(before.get("race").stream().filter(row -> !Objects.equals(row.get("ID"), race.getId())).toList()));
    }

    @Test
    void deleteResultsTwiceIsANoOp() throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        assertThat(deleteResults(race.getId()).getResponse().getStatus()).isEqualTo(200);
        var before = snapshot();
        var response = deleteResults(race.getId()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(200),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("Resultados borrados correctamente"),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1})
    void deleteResultsRejectsNonCurrentSeasonBeforeWriting(int offset) throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        fresh.executeWithoutResult(tx -> jdbc.update("update season set number=? where id=?",
                Constants.ACTUAL_SEASON + offset, race.getSeason().getId()));
        var before = snapshot();
        var response = deleteResults(race.getId()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(409),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("temporada actual"),
                () -> verify(resultRows, never()).deleteByRaceId(anyInt()),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @Test
    void deletingPreviousSeasonResultsReturnsNeutralConflictWithoutWrites() throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        fresh.executeWithoutResult(tx -> jdbc.update("update season set number=? where id=?",
                Constants.ACTUAL_SEASON - 1, race.getSeason().getId()));
        var before = snapshot();
        var cacheVersion = jdbc.queryForList("select * from cache");
        var response = deleteResults(race.getId()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(409),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8))
                        .isEqualTo("Solo se pueden modificar carreras de la temporada actual"),
                () -> verify(resultRows, never()).deleteByRaceId(anyInt()),
                () -> assertThat(snapshot()).isEqualTo(before),
                () -> assertThat(jdbc.queryForList("select * from cache")).isEqualTo(cacheVersion));
    }

    @Test
    void deleteResultsForUnknownRaceIs404WithoutWrites() throws Exception {
        var before = snapshot();
        var response = deleteResults(999999).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(404),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).contains("No se ha encontrado la carrera"),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @Test
    void deleteResultsFailureBeforeCommitRollsBackEverything() throws Exception {
        assertThat(close(body()).getResponse().getStatus()).isEqualTo(200);
        var before = snapshot();
        List<Integer> pendingState = new ArrayList<>();
        List<Integer> completion = new ArrayList<>();
        doAnswer(call -> {
            // Execute a real bulk delete before failing; repository query methods are abstract.
            jdbc.update("delete from result where race_id=?", call.<Integer>getArgument(0));
            assertThat(jdbc.queryForObject("select count(*) from result where race_id=?", Integer.class, race.getId())).isZero();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    em.flush();
                    pendingState.add(jdbc.queryForObject("select finished from race where id=?", Integer.class, race.getId()));
                    for (String table : List.of("fantasy_points_driver", "fantasy_points_team"))
                        pendingState.add(jdbc.queryForObject("select count(*) from " + table + " where race_id=?", Integer.class, race.getId()));
                    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Delete temporarily unavailable");
                }
                @Override public void afterCompletion(int status) { completion.add(status); }
            });
            return null;
        }).when(resultRows).deleteByRaceId(race.getId().intValue());
        var response = deleteResults(race.getId()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(503),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo("Delete temporarily unavailable"),
                () -> assertThat(pendingState).as("all changes must precede the same commit").containsExactly(0, 0, 0),
                () -> assertThat(completion).containsExactly(TransactionSynchronization.STATUS_ROLLED_BACK),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    private Map<String, List<Map<String, Object>>> withoutGeneratedIds(Map<String, List<Map<String, Object>>> state) {
        Map<String, List<Map<String, Object>>> normalized = new LinkedHashMap<>();
        state.forEach((table, rows) -> normalized.put(table, rows.stream().map(row -> {
            Map<String, Object> values = new TreeMap<>(row);
            if (!table.equals("race")) values.remove("ID");
            return values;
        }).sorted(Comparator.comparing(Object::toString)).toList()));
        return normalized;
    }

    private void restore(Map<String, List<Map<String, Object>>> state) {
        fresh.executeWithoutResult(tx -> {
            List<String> reversed = new ArrayList<>(TABLES);
            Collections.reverse(reversed);
            reversed.forEach(table -> jdbc.update("delete from " + table));
            state.forEach((table, rows) -> rows.forEach(row -> jdbc.update("insert into " + table + " ("
                    + String.join(",", row.keySet()) + ") values ("
                    + String.join(",", Collections.nCopies(row.size(), "?")) + ")", row.values().toArray())));
        });
    }

    private void assertFailure(CloseBody body, int status, String message) throws Exception {
        // Stubbing a spy through Spring's cache proxy can itself run its eviction advice.
        // Establish the cache baseline after fault injection and before the actual HTTP call.
        caches.getCache(Constants.CACHE_STATS).put("close-sentinel", "old statistics");
        var before = snapshot();
        int version = version();
        MvcResult response = close(body);
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(status),
                () -> assertThat(response.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(message),
                () -> assertThat(snapshot()).isEqualTo(before),
                () -> assertThat(version()).isEqualTo(version),
                () -> verify(notifier, never()).publish(),
                () -> assertThat(caches.getCache(Constants.CACHE_STATS).get("close-sentinel", String.class))
                        .isEqualTo("old statistics"));
    }

    private ResponseEntity<String> saveFantasy(String operation, int raceId) {
        try {
            return operation.equals("saveDriverTeamPoints")
                    ? fantasy.saveDriverTeamPoints(raceId) : fantasyPrices.saveDriverTeamPrices(raceId);
        } catch (ResponseStatusException exception) {
            return new ResponseStatusExceptionHandler().handle(exception);
        }
    }

    private int version() {
        return fresh.execute(tx -> jdbc.queryForObject("select version from cache where name='general_cache'", Integer.class));
    }

    @ParameterizedTest
    @CsvSource({"-1,false", "1,false", "-1,true"})
    void historicalCloseRejectsBeforeAnyWriteAcrossARealCommitBoundary(int offset, boolean noResults) throws Exception {
        fresh.executeWithoutResult(tx -> {
            jdbc.update("update season set number=? where id=?", Constants.ACTUAL_SEASON + offset, race.getSeason().getId());
            if (noResults) jdbc.update("delete from result where race_id=?", race.getId());
        });
        // The request still claims the current season: eligibility comes from the stored race.
        var before = snapshot();
        var response = close(body()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(409),
                () -> assertThat(response.getContentType()).startsWith("text/plain"),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("temporada actual"),
                () -> assertThat(snapshot()).as("committed race, result and all four Fantasy tables").isEqualTo(before),
                () -> assertThat(version()).isEqualTo(40),
                () -> verify(results, never()).saveResults(anyList()),
                () -> verify(races, never()).saveRace(any()),
                () -> verify(notifier, never()).publish());
    }

    @ParameterizedTest
    @CsvSource({"saveDriverTeamPoints,-1,false", "saveDriverTeamPrices,-1,false",
            "saveDriverTeamPoints,1,false", "saveDriverTeamPrices,1,false",
            "saveDriverTeamPoints,-1,true", "saveDriverTeamPrices,-1,true"})
    void fantasyServicesRejectNonCurrentSeasonsEvenWithoutResults(String endpoint, int offset, boolean noResults) throws Exception {
        fresh.executeWithoutResult(tx -> {
            jdbc.update("update season set number=? where id=?", Constants.ACTUAL_SEASON + offset, race.getSeason().getId());
            if (noResults) jdbc.update("delete from result where race_id=?", race.getId());
        });
        var before = snapshot();
        var response = saveFantasy(endpoint, race.getId().intValue());
        assertAll(
                () -> assertThat(response.getStatusCode().value()).isEqualTo(409),
                () -> assertThat(response.getHeaders().getContentType().toString()).startsWith("text/plain"),
                () -> assertThat(response.getBody()).containsIgnoringCase("temporada actual"),
                () -> assertThat(snapshot()).isEqualTo(before),
                () -> assertThat(version()).isEqualTo(40));
    }

    @ParameterizedTest
    @ValueSource(strings = {"saveDriverTeamPoints", "saveDriverTeamPrices"})
    void unknownRaceRemains404ForBothFantasyServices(String endpoint) throws Exception {
        var before = snapshot();
        var response = saveFantasy(endpoint, 999999);
        assertAll(
                () -> assertThat(response.getStatusCode().value()).isEqualTo(404),
                () -> assertThat(response.getHeaders().getContentType().toString()).startsWith("text/plain"),
                () -> assertThat(response.getBody()).contains("No se ha encontrado la carrera"),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @Test
    void historicalResultServiceAndRaceEditsStillCommit() throws Exception {
        fresh.executeWithoutResult(tx -> jdbc.update("update season set number=? where id=?",
                Constants.ACTUAL_SEASON - 1, race.getSeason().getId()));
        CloseBody request = body();
        request.race().getSeason().setNumber(Constants.ACTUAL_SEASON - 1);
        request.race().setFinished(0);
        assertThat(results.saveResults(request.results()).getStatusCode().value()).isEqualTo(200);
        mvc.perform(put("/races/save").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(request.race()))).andExpect(status().isOk());
        fresh.executeWithoutResult(tx -> {
            assertThat(em.find(Race.class, race.getId()).getDateStart()).isEqualTo(request.race().getDateStart());
            assertThat(jdbc.queryForObject("select pole from result where driver_id=?", Integer.class, ana.getId())).isEqualTo(1);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"saveDriverTeamPoints", "saveDriverTeamPrices"})
    void historicalLastRaceCannotUseTheNoNextRaceSuccessShortcut(String endpoint) throws Exception {
        fresh.executeWithoutResult(tx -> {
            jdbc.update("update season set number=? where id=?", Constants.ACTUAL_SEASON - 1, race.getSeason().getId());
            em.find(Race.class, race.getId()).setDateStart(later.getDateStart().plusDays(1));
        });
        var before = snapshot();
        var response = saveFantasy(endpoint, race.getId().intValue());
        assertAll(
                () -> assertThat(response.getStatusCode().value()).isEqualTo(409),
                () -> assertThat(response.getHeaders().getContentType().toString()).startsWith("text/plain"),
                () -> assertThat(response.getBody()).containsIgnoringCase("temporada actual"),
                () -> assertThat(snapshot()).isEqualTo(before));
    }

    @Test
    void historicalSprintAndPenaltyEditsStillCommit() throws Exception {
        long[] ids = fresh.execute(tx -> {
            jdbc.update("update season set number=? where id=?", Constants.ACTUAL_SEASON - 1, race.getSeason().getId());
            SprintPosition position = persist(new SprintPosition(null, 1, 8));
            PenaltySeverity severity = persist(new PenaltySeverity(null, "GRAVE"));
            return new long[] {position.getId(), severity.getId()};
        });
        CloseBody request = body();
        request.race().getSeason().setNumber(Constants.ACTUAL_SEASON - 1);
        SprintDTO sprint = new SprintDTO(null, request.race(), request.results().getFirst().getDriver(),
                new SprintPositionDTO(ids[0], 1, 8));
        mvc.perform(put("/sprints/save").contentType(MediaType.APPLICATION_JSON)
                .header("X-Results-Version", mvc.perform(get("/sprints/race").param("raceId", race.getId().toString()))
                        .andReturn().getResponse().getHeader("X-Results-Version"))
                .content(json.writeValueAsString(List.of(sprint)))).andExpect(status().isOk());
        PenaltyDTO penalty = new PenaltyDTO(null, request.race(), request.results().getFirst().getDriver(),
                "Historical correction", new PenaltySeverityDTO(ids[1], "GRAVE"), request.race().getSeason());
        mvc.perform(put("/penalties/save").param("driverId", ana.getId().toString())
                .param("raceId", race.getId().toString()).param("severityId", Long.toString(ids[1]))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(List.of(penalty))))
                .andExpect(status().isOk());
        fresh.executeWithoutResult(tx -> {
            assertThat(jdbc.queryForObject("select count(*) from sprint where race_id=?", Integer.class, race.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select reason from penalty where race_id=?", String.class, race.getId())).isEqualTo("Historical correction");
        });
    }

    @Test
    void closeCommitsTheSameRowsAsTheIndividualServicesUsingDatabaseFields() throws Exception {
        CloseBody request = body();
        var before = snapshot();
        assertThat(results.saveResults(request.results()).getStatusCode().value()).isEqualTo(200);
        RaceDTO finished = copy(request.race());
        finished.setName(race.getName());
        finished.setFlagImage(race.getFlagImage());
        finished.setCircuitImage(race.getCircuitImage());
        finished.setFinished(race.getFinished());
        assertThat(races.saveRace(finished).getStatusCode().value()).isEqualTo(200);
        fresh.executeWithoutResult(tx -> em.find(Race.class, race.getId()).setFinished(1));
        assertThat(fantasy.saveDriverTeamPoints(race.getId().intValue()).getStatusCode().value()).isEqualTo(200);
        assertThat(fantasyPrices.saveDriverTeamPrices(race.getId().intValue()).getStatusCode().value()).isEqualTo(200);
        var expected = withoutGeneratedIds(snapshot());
        // Prove the individual services actually changed each of the six tables.
        TABLES.forEach(table -> assertThat(expected.get(table)).as(table)
                .isNotEqualTo(withoutGeneratedIds(before).get(table)));
        restore(before);
        MvcResult response = close(request);
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(200),
                () -> assertThat(response.getResponse().getContentType()).startsWith("text/plain"),
                () -> assertThat(response.getResponse().getContentAsString()).isEqualTo(
                        "Carrera cerrada correctamente. Precios guardados correctamente. Se han conservado 0 precios manuales."),
                () -> assertThat(response.getResponse().getHeader("X-Results-Version")).isNotBlank(),
                () -> assertThat(withoutGeneratedIds(snapshot())).isEqualTo(expected),
                () -> fresh.executeWithoutResult(tx -> {
                    assertThat(em.find(Position.class, winner.getId()).getPoints()).isEqualTo(25);
                    assertThat(em.find(Driver.class, ana.getId()).getName()).isEqualTo("Ana");
                }));
    }

    @Test
    void stepsShareOneTransactionAndFlushAndClearBeforeReadingTheNextStep() throws Exception {
        List<Object> managedByPreviousStep = new ArrayList<>();
        List<String> steps = new ArrayList<>();
        List<Integer> completion = new ArrayList<>();
        Object[] transaction = new Object[1];
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            transaction[0] = em.getDelegate();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { completion.add(status); }
                @Override public void beforeCommit(boolean readOnly) {
                    assertThat(caches.getCache(Constants.CACHE_STATS).get("close-sentinel")).isNotNull();
                    assertThat(jdbc.queryForObject("select version from cache where name='general_cache'", Integer.class)).isEqualTo(40);
                }
            });
            Object response = call.callRealMethod();
            managedByPreviousStep.addAll(em.createQuery("from Result", Result.class).getResultList());
            steps.add("results");
            return response;
        }).when(results).saveResults(anyList());
        doAnswer(call -> {
            assertCleared(managedByPreviousStep, transaction[0]);
            assertThat(jdbc.queryForObject("select pole from result where driver_id=?", Integer.class, ana.getId())).isEqualTo(1);
            Object response = call.callRealMethod();
            managedByPreviousStep.add(em.find(Race.class, race.getId()));
            steps.add("race");
            return response;
        }).when(races).saveRace(any());
        doAnswer(call -> {
            assertCleared(managedByPreviousStep, transaction[0]);
            assertThat(em.find(Race.class, race.getId()).getFinished()).isEqualTo(1);
            Object response = call.callRealMethod();
            managedByPreviousStep.addAll(em.createQuery("from FantasyPointsDriver", FantasyPointsDriver.class).getResultList());
            steps.add("points");
            return response;
        }).when(fantasy).saveDriverTeamPoints(anyInt(), anyMap());
        doAnswer(call -> {
            assertCleared(managedByPreviousStep, transaction[0]);
            steps.add("prices");
            return call.callRealMethod();
        }).when(fantasyPrices).saveDriverTeamPrices(anyInt(), anyMap());
        doAnswer(call -> {
            // A separate transaction can see the new rows only once the close committed.
            Integer committedFinished = fresh.execute(tx -> jdbc.queryForObject("select finished from race where id=?",
                    Integer.class, race.getId()));
            assertThat(committedFinished).isEqualTo(1);
            return call.callRealMethod();
        }).when(notifier).publish();
        caches.getCache(Constants.CACHE_STATS).put("close-sentinel", "old statistics");
        MvcResult response = close(body());
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(200),
                () -> assertThat(steps).containsExactly("results", "race", "points", "prices"),
                () -> assertThat(completion).containsExactly(TransactionSynchronization.STATUS_COMMITTED),
                () -> assertThat(version()).isEqualTo(41),
                () -> verify(notifier, times(1)).publish(),
                () -> assertThat(caches.getCache(Constants.CACHE_STATS).get("close-sentinel")).isNull());
    }

    private void assertCleared(List<Object> previous, Object transaction) {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        assertThat(em.getDelegate()).isSameAs(transaction);
        previous.forEach(entity -> assertThat(em.contains(entity)).as("previous step entity must be detached").isFalse());
        previous.clear();
    }

    @Test
    void submittedDateSelectsTheNextRaceAfterTheUpdatedCalendarPosition() throws Exception {
        CloseBody request = body();
        request.race().setDateStart(next.getDateStart().plusDays(1));
        var oldNextPrices = snapshot().get("fantasy_price_driver").stream()
                .filter(row -> Objects.equals(row.get("RACE_ID"), next.getId())).toList();
        MvcResult response = close(request);
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(200),
                () -> fresh.executeWithoutResult(tx -> {
                    assertThat(em.find(Race.class, race.getId()).getDateStart()).isEqualTo(request.race().getDateStart());
                    assertThat(jdbc.queryForObject("select count(*) from fantasy_price_driver where race_id=?", Integer.class, later.getId())).isEqualTo(2);
                    assertThat(jdbc.queryForObject("select count(*) from fantasy_price_team where race_id=?", Integer.class, later.getId())).isEqualTo(1);
                }),
                () -> assertThat(snapshot().get("fantasy_price_driver").stream()
                        .filter(row -> Objects.equals(row.get("RACE_ID"), next.getId())).toList()).isEqualTo(oldNextPrices));
    }

    @Test
    void lastRaceIsSuccessfulAndCommitsPointsWithoutChangingPrices() throws Exception {
        CloseBody request = body();
        request.race().setDateStart(later.getDateStart().plusDays(1));
        var before = snapshot();
        MvcResult response = close(request);
        var after = snapshot();
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(200),
                () -> assertThat(response.getResponse().getContentType()).startsWith("text/plain"),
                () -> assertThat(response.getResponse().getContentAsString()).isNotBlank(),
                () -> assertThat(after.get("fantasy_price_driver")).isEqualTo(before.get("fantasy_price_driver")),
                () -> assertThat(after.get("fantasy_price_team")).isEqualTo(before.get("fantasy_price_team")),
                () -> assertThat(after.get("fantasy_points_driver")).isNotEqualTo(before.get("fantasy_points_driver")),
                () -> assertThat(after.get("fantasy_points_team")).isNotEqualTo(before.get("fantasy_points_team")),
                () -> assertThat(version()).isEqualTo(41));
    }

    static Stream<Consumer<CloseBody>> invalidBatches() {
        return Stream.of(
                b -> b.results().clear(), b -> b.results().add(null),
                b -> b.results().get(1).setRace(null), b -> b.results().get(1).getRace().setId(null),
                b -> b.results().get(1).getRace().setId(9999L),
                b -> b.results().forEach(row -> row.getRace().setId(9999L)),
                b -> b.results().get(1).getRace().setSeason(null),
                b -> b.results().get(1).getRace().getSeason().setId(null),
                b -> b.results().get(1).getRace().getSeason().setId(9999L),
                b -> b.results().get(1).setDriver(null), b -> b.results().get(1).getDriver().setId(null),
                b -> b.results().get(1).getDriver().setSeason(null),
                b -> b.results().get(1).getDriver().getSeason().setId(null),
                b -> b.results().get(1).getDriver().getSeason().setId(9999L),
                b -> b.results().get(1).setDriver(b.results().get(0).getDriver()),
                b -> b.results().get(1).setPosition(new PositionDTO()),
                b -> b.results().get(1).setPosition(b.results().get(0).getPosition()),
                b -> b.results().get(1).setPole(1), b -> b.results().get(1).setFastlap(1),
                b -> b.results().get(1).setPole(-1), b -> b.results().get(1).setPole(2),
                b -> b.results().get(1).setFastlap(-1), b -> b.results().get(1).setFastlap(2));
    }

    @ParameterizedTest
    @MethodSource("invalidBatches")
    void invalidBatchReturns400AndDoesNotWrite(Consumer<CloseBody> invalidate) throws Exception {
        CloseBody request = body();
        invalidate.accept(request);
        var before = snapshot();
        MvcResult response = close(request);
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(400),
                () -> assertThat(snapshot()).isEqualTo(before),
                () -> assertThat(version()).isEqualTo(40),
                () -> verify(notifier, never()).publish());
    }

    @ParameterizedTest
    @ValueSource(strings = {"race", "id", "results"})
    void missingRequiredCloseFieldsDoNotWrite(String missing) throws Exception {
        CloseBody request = body();
        if (missing.equals("race")) request = new CloseBody(null, request.results());
        else if (missing.equals("id")) request.race().setId(null);
        else request = new CloseBody(request.race(), null);
        var before = snapshot();
        MvcResult response = close(request);
        assertAll(
                () -> assertThat(response.getResponse().getStatus()).isEqualTo(400),
                () -> assertThat(snapshot()).isEqualTo(before),
                () -> assertThat(version()).isEqualTo(40));
    }

    @Test
    void unknownRaceIs404WithoutWrites() throws Exception {
        CloseBody request = body();
        request.race().setId(9999L);
        request.results().forEach(row -> row.getRace().setId(9999L));
        assertFailure(request, 404, "No se ha encontrado la carrera");
    }

    @Test
    void failureUpdatingRaceRollsBackAlreadyReplacedResults() throws Exception {
        CloseBody request = body();
        // Forzar el conflicto en el guardado real: el cierre ignora el nombre del cliente.
        doAnswer(call -> {
            call.<RaceDTO>getArgument(0).setName(next.getName());
            return call.callRealMethod();
        }).when(races).saveRace(any());
        assertFailure(request, 409,
                "Ya existe una carrera con ese nombre en la temporada o hay otro guardado simultáneo");
    }

    @Test
    void missingDriverPriceRollsBackResultsAndFinishedRace() throws Exception {
        fresh.executeWithoutResult(tx -> jdbc.update("delete from fantasy_price_driver where driver_id=?", bea.getId()));
        ReflectionTestUtils.setField(closeService, "electionEnabled", true);
        try {
            assertFailure(body(), 422, "Faltan precios para Bea en la carrera GP");
        } finally {
            ReflectionTestUtils.setField(closeService, "electionEnabled", false);
        }
    }

    @Test
    void closedFantasySkipsCalculationWhenUnclassifiedDriverHasNoPrice() throws Exception {
        fresh.executeWithoutResult(tx -> jdbc.update("delete from fantasy_price_driver where driver_id=?", bea.getId()));
        CloseBody request = body();
        request.results().getLast().setPosition(null);
        var before = snapshot();

        var response = close(request).getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                "Carrera cerrada correctamente. Fantasy no calculado: faltan precios de Bea. "
                + "Reabre y cierra la carrera tras fijar los precios para calcularlo.");
        fresh.executeWithoutResult(tx -> {
            assertThat(em.find(Race.class, race.getId()).getFinished()).isEqualTo(1);
            assertThat(resultRows.findByRaceId(race.getId().intValue()))
                    .filteredOn(row -> row.getDriver().getId().equals(bea.getId()))
                    .singleElement().extracting(Result::getPosition).isNull();
        });
        for (String table : List.of("fantasy_points_driver", "fantasy_points_team", "fantasy_price_driver", "fantasy_price_team")) {
            assertThat(snapshot().get(table)).as(table).isEqualTo(before.get(table));
        }
        verify(fantasy, never()).saveDriverTeamPoints(anyInt(), anyMap());
        verify(fantasyPrices, never()).saveDriverTeamPrices(anyInt(), anyMap());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closedFantasyPublishesResultsWithoutPricesAndCanBeRecalculated(boolean allMissing) throws Exception {
        fresh.executeWithoutResult(tx -> {
            jdbc.update("delete from fantasy_points_driver");
            jdbc.update("delete from fantasy_points_team");
            jdbc.update("delete from fantasy_price_team");
            jdbc.update("delete from fantasy_price_driver");
            if (!allMissing) persist(new FantasyPriceDriver(null, ana,
                    em.find(Race.class, race.getId()), 25_000_000));
        });
        var before = snapshot();
        var response = close(body()).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(200),
                () -> assertThat(response.getContentType()).startsWith("text/plain"),
                () -> assertThat(response.getHeader("X-Results-Version")).isNotBlank(),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                        "Carrera cerrada correctamente. Fantasy no calculado: faltan precios de "
                        + (allMissing ? "Ana, Bea" : "Bea")
                        + ". Reabre y cierra la carrera tras fijar los precios para calcularlo."),
                () -> fresh.executeWithoutResult(tx -> {
                    assertThat(em.find(Race.class, race.getId()).getFinished()).isEqualTo(1);
                    assertThat(jdbc.queryForObject("select pole from result where driver_id=?", Integer.class, ana.getId())).isEqualTo(1);
                    assertThat(jdbc.queryForObject("select position_id from result where driver_id=?", Long.class, ana.getId())).isEqualTo(winner.getId());
                    assertThat(jdbc.queryForObject("select count(*) from result where race_id=?", Integer.class, race.getId())).isEqualTo(2);
                }),
                () -> List.of("fantasy_points_driver", "fantasy_points_team", "fantasy_price_driver", "fantasy_price_team")
                        .forEach(table -> assertThat(snapshot().get(table)).as(table).isEqualTo(before.get(table))));

        assertThat(deleteResults(race.getId()).getResponse().getStatus()).isEqualTo(200);
        fresh.executeWithoutResult(tx -> {
            assertThat(em.find(Race.class, race.getId()).getFinished()).isZero();
            assertThat(resultRows.findByRaceId(race.getId().intValue())).isEmpty();
        });
        fantasyPrices.saveAdminPrices(race.getId().intValue(), new AdminPricesDTO.Update(
                List.of(new AdminPricesDTO.Price(ana.getId(), java.math.BigDecimal.valueOf(25_000_000)),
                        new AdminPricesDTO.Price(bea.getId(), java.math.BigDecimal.valueOf(25_000_000))), List.of()));
        var recalculated = close(body()).getResponse();
        assertThat(recalculated.getStatus()).isEqualTo(200);
        assertThat(recalculated.getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                "Carrera cerrada correctamente. Precios guardados correctamente. Se han conservado 0 precios manuales.");
        fresh.executeWithoutResult(tx -> {
            assertThat(em.find(Race.class, race.getId()).getFinished()).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from fantasy_points_driver where race_id=?", Integer.class, race.getId())).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from fantasy_points_team where race_id=?", Integer.class, race.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from fantasy_price_driver where race_id=?", Integer.class, next.getId())).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from fantasy_price_team where race_id=?", Integer.class, next.getId())).isEqualTo(1);
        });
    }

    @ParameterizedTest
    @CsvSource({"results,422", "results,503", "race,422", "race,503",
            "points,422", "points,503", "prices,422", "prices,503"})
    void returnedErrorStatusAndTextAtEachStepRollBackEveryEarlierWrite(String step, int status) throws Exception {
        ResponseEntity<String> failure = ResponseEntity.status(status).body("Rejected by " + step);
        switch (step) {
            case "results" -> doReturn(failure).when(results).saveResults(anyList());
            case "race" -> doReturn(failure).when(races).saveRace(any());
            case "points" -> doReturn(failure).when(fantasy).saveDriverTeamPoints(anyInt(), anyMap());
            case "prices" -> doReturn(failure).when(fantasyPrices).saveDriverTeamPrices(anyInt(), anyMap());
            default -> throw new AssertionError(step);
        }
        assertFailure(body(), status, "Rejected by " + step);
        // Later steps must not be attempted even for an error returned rather than thrown.
        if (step.equals("results")) verify(races, never()).saveRace(any());
        if (List.of("results", "race").contains(step)) verify(fantasy, never()).saveDriverTeamPoints(anyInt(), anyMap());
        if (!step.equals("prices")) verify(fantasyPrices, never()).saveDriverTeamPrices(anyInt(), anyMap());
    }

    @Test
    void conflictAfterPriceInsertsRollsBackAllSixTables() throws Exception {
        List<Boolean> reachedAfterWrites = new ArrayList<>();
        doAnswer(call -> {
            Object saved = new SimpleJpaRepository<>(FantasyPriceTeam.class, em)
                    .saveAllAndFlush(call.<Iterable<FantasyPriceTeam>>getArgument(0));
            assertThat(jdbc.queryForObject("select finished from race where id=?", Integer.class, race.getId())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select points from fantasy_points_driver where driver_id=?", Integer.class, ana.getId())).isNotEqualTo(99);
            reachedAfterWrites.add(true);
            throw new DataIntegrityViolationException("Forced conflict AFTER prices flushed: " + saved.getClass().getSimpleName());
        }).when(teamPrices).saveAllAndFlush(any());
        assertFailure(body(), 409, "Otro guardado simultáneo ha modificado los precios. Vuelve a intentarlo");
        assertThat(reachedAfterWrites).containsExactly(true);
    }

    @Test
    void thrownPriceFailureExitsTheTransactionByRollbackBeforeHttpAdviceHandlesIt() throws Exception {
        List<Integer> completion = new ArrayList<>();
        doAnswer(call -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) { completion.add(status); }
            });
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Prices temporarily unavailable");
        }).when(fantasyPrices).saveDriverTeamPrices(anyInt(), anyMap());
        assertFailure(body(), 503, "Prices temporarily unavailable");
        assertThat(completion).containsExactly(TransactionSynchronization.STATUS_ROLLED_BACK);
    }

    @Test
    void deploySmokeTableIncludesTheCloseEndpoint() throws Exception {
        Path deploy = Path.of("..", "DEPLOY.md");
        assertThat(Files.readAllLines(deploy).stream()
                .anyMatch(line -> line.strip().startsWith("|") && line.contains("/races/close") && line.contains("PUT")))
                .as("DEPLOY.md smoke checks need a PUT /races/close row").isTrue();
    }
}
