package formula.bollo.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import formula.bollo.entity.*;
import formula.bollo.mapper.RaceMapper;
import formula.bollo.mapper.ResultMapper;
import formula.bollo.mapper.SprintMapper;
import formula.bollo.repository.RaceRepository;
import formula.bollo.utils.Constants;
import jakarta.persistence.EntityManager;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:race-results-protection;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR;LOCK_TIMEOUT=10000",
    "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
    "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
    "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never",
    "spring.jpa.open-in-view=false", "jwt.secret=results-protection-test-secret-at-least-32-bytes",
    "spring.mail.host=localhost", "spring.mail.username=results-test@example.com"
})
@AutoConfigureMockMvc(addFilters = false)
@Execution(ExecutionMode.SAME_THREAD)
class RaceResultsProtectionHttpTest {
    // Wire contract: GET and successful PUT expose X-Results-Version; PUT echoes it.
    // No production DTO, entity accessor or migration introduced by these tests.
    private static final String VERSION = "X-Results-Version";
    private static final List<String> STATE_TABLES = List.of("race", "result", "sprint",
            "fantasy_price_driver", "fantasy_price_team", "fantasy_points_driver", "fantasy_points_team", "cache");
    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager manager;
    @Autowired RaceRepository races;
    @Autowired RaceMapper raceMapper;
    @Autowired ResultMapper resultMapper;
    @Autowired SprintMapper sprintMapper;
    @Autowired WebApplicationContext context;
    @Autowired UrlBasedCorsConfigurationSource corsConfigurationSource;

    private TransactionTemplate tx;
    private Race race;
    private Race next;
    private Driver ana;
    private Driver bea;
    private Driver absent;
    private Team team;
    private Team otherTeam;
    private Position first;
    private Position second;
    private SprintPosition sprintFirst;
    private SprintPosition sprintSecond;
    private String closeBody;
    private String sprintBody;

    @BeforeEach
    void seedCommittedFixtures() {
        tx = new TransactionTemplate(manager);
        // H2-only fixture supplies the future columns, including defaults for old rows.
        for (String table : List.of("fantasy_price_driver", "fantasy_price_team"))
            jdbc.execute("alter table " + table + " add column if not exists manual boolean not null default false");
        tx.executeWithoutResult(status -> {
            Season season = persist(new Season(null, "Season", Constants.ACTUAL_SEASON, 2026));
            team = persist(new Team(null, "Team", "", "", season));
            otherTeam = persist(new Team(null, "Absent team", "", "", season));
            ana = persist(new Driver(null, "Ana", 1, "", season, team));
            bea = persist(new Driver(null, "Bea", 2, "", season, team));
            absent = persist(new Driver(null, "Absent", 3, "", season, otherTeam));
            race = persist(new Race(null, "GP", "", "", LocalDateTime.of(2026, 5, 1, 12, 0), season, 0));
            next = persist(new Race(null, "Next", "", "", race.getDateStart().plusDays(7), season, 0));
            first = persist(new Position(null, 1, 25));
            second = persist(new Position(null, 2, 18));
            sprintFirst = persist(new SprintPosition(null, 1, 8));
            sprintSecond = persist(new SprintPosition(null, 2, 7));
            Result a = persist(new Result(null, race, ana, first, 1, 1));
            Result b = persist(new Result(null, race, bea, second, 0, 0));
            Sprint sa = persist(new Sprint(null, race, ana, sprintFirst));
            Sprint sb = persist(new Sprint(null, race, bea, sprintSecond));
            persist(new FantasyPriceDriver(null, ana, race, 10_000_000));
            persist(new FantasyPriceDriver(null, bea, race, 10_000_000));
            persist(new FantasyPriceDriver(null, absent, race, 9_000_000));
            persist(new FantasyPriceTeam(null, otherTeam, race, 9_000_000));
            persist(new FantasyPriceDriver(null, ana, next, 12_000_000));
            persist(new FantasyPriceDriver(null, bea, next, 27_000_000));
            persist(new FantasyPriceDriver(null, absent, next, 14_000_000));
            persist(new FantasyPriceTeam(null, team, next, 18_000_000));
            persist(new FantasyPriceTeam(null, otherTeam, next, 19_000_000));
            persist(new Cache("general_cache", 40));
            closeBody = json.writeValueAsString(Map.of("race", raceMapper.raceToRaceDTO(race),
                    "results", resultMapper.convertResultsToResultsDTO(List.of(a, b))));
            sprintBody = json.writeValueAsString(sprintMapper.convertSprintsToSprintsDTO(List.of(sa, sb)));
        });
    }

    @AfterEach
    void cleanCommittedFixtures() {
        tx.executeWithoutResult(status -> {
            for (String table : List.of("fantasy_price_team", "fantasy_price_driver", "fantasy_points_team",
                    "fantasy_points_driver", "sprint", "result", "race", "driver", "team",
                    "sprint_position", "position", "season", "cache")) jdbc.update("delete from " + table);
        });
    }

    @ParameterizedTest
    @CsvSource({"true,false", "true,true", "false,false", "false,true"})
    void adminCreatesOrChangesPricesAsManualButUnchangedRowsKeepTheirFlag(boolean create, boolean previousManual) throws Exception {
        mark("fantasy_price_driver", bea.getId(), previousManual);
        mark("fantasy_price_team", otherTeam.getId(), previousManual);
        if (create) {
            jdbc.update("delete from fantasy_price_driver where race_id=? and driver_id=?", next.getId(), ana.getId());
            jdbc.update("delete from fantasy_price_team where race_id=? and team_id=?", next.getId(), team.getId());
        }
        String body = json.writeValueAsString(Map.of(
                "drivers", List.of(Map.of("id", ana.getId(), "price", 15_000_000), Map.of("id", bea.getId(), "price", 27_000_000)),
                "teams", List.of(Map.of("id", team.getId(), "price", 16_000_000), Map.of("id", otherTeam.getId(), "price", 19_000_000))));
        // A second identical admin submission must also retain the new manual flags.
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThat(mvc.perform(put("/fantasy/adminPrices").param("raceId", next.getId().toString())
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus()).isEqualTo(200);
            assertAll(
                    () -> assertPrice("fantasy_price_driver", ana.getId(), 15_000_000, true),
                    () -> assertPrice("fantasy_price_team", team.getId(), 16_000_000, true),
                    () -> assertPrice("fantasy_price_driver", bea.getId(), 27_000_000, previousManual),
                    () -> assertPrice("fantasy_price_team", otherTeam.getId(), 19_000_000, previousManual));
        }
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    void closingAgainKeepsManualRowsAndRegeneratesOnlyAutomaticPrices(boolean manualDriver, boolean manualTeam) throws Exception {
        mark("fantasy_price_driver", ana.getId(), manualDriver);
        mark("fantasy_price_driver", absent.getId(), true);
        mark("fantasy_price_team", team.getId(), manualTeam);
        mark("fantasy_price_team", otherTeam.getId(), true);
        var protectedRows = manualRows();
        int kept = 2 + (manualDriver ? 1 : 0) + (manualTeam ? 1 : 0);
        for (int attempt = 0; attempt < 2; attempt++) {
            var response = save(false, loadedVersion(false)).getResponse();
            assertAll(
                    () -> assertThat(response.getStatus()).as("no unique-key collision").isEqualTo(200),
                    () -> assertThat(manualRows()).as("manual identities, values and flags survive").isEqualTo(protectedRows),
                    () -> assertPrice("fantasy_price_driver", ana.getId(), manualDriver ? 12_000_000 : 14_200_000, manualDriver),
                    () -> assertPrice("fantasy_price_driver", bea.getId(), 13_000_000, false),
                    // Existing team rule uses generated driver prices: 70% of 14.2m + 30% of 13m.
                    () -> assertPrice("fantasy_price_team", team.getId(), manualTeam ? 18_000_000 : 13_840_000, manualTeam),
                    () -> assertThat(jdbc.queryForObject("select count(*) from fantasy_price_driver where race_id=?", Integer.class, next.getId())).isEqualTo(3),
                    () -> assertThat(jdbc.queryForObject("select count(*) from fantasy_price_team where race_id=?", Integer.class, next.getId())).isEqualTo(2),
                    () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("precios manuales")
                            .containsPattern("\\b" + kept + "\\b"));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void loadingStoredAndEmptyRowsReturnsAServerVersion(boolean sprint) throws Exception {
        String existing = requiredVersion(load(sprint, race.getId()));
        String empty = requiredVersion(load(sprint, next.getId()));
        assertThat(requiredVersion(load(sprint, race.getId()))).isEqualTo(existing);
        assertThat(requiredVersion(load(sprint, next.getId()))).isEqualTo(empty);
        assertThat(empty).isNotEqualTo(existing);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void corsExposesTheResultsVersionSoBrowserFormsCanUseThePrecondition(boolean sprint) throws Exception {
        // Exercise the real CORS configuration without authentication or opening a socket.
        var browser = MockMvcBuilders.webAppContextSetup(context).addFilters(new CorsFilter(corsConfigurationSource)).build();
        var response = browser.perform(get(sprint ? "/sprints/race" : "/results/raceByPilots")
                .param("raceId", race.getId().toString()).header("Origin", Constants.PRODUCTION_FRONTEND)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Access-Control-Expose-Headers")).containsIgnoringCase(VERSION);
    }

    @ParameterizedTest
    @CsvSource({"false,position", "false,retired", "false,pole", "false,fastlap", "false,driver", "true,position", "true,retired", "true,driver"})
    void storedBusinessChangesInvalidateTheLoadedVersion(boolean sprint, String change) throws Exception {
        String previous = requiredVersion(load(sprint, race.getId()));
        changeStoredRow(sprint, change);
        assertThat(requiredVersion(load(sprint, race.getId()))).isNotEqualTo(previous);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void versionsIgnoreRowIdsAndInsertionOrderAndUnrelatedPublications(boolean sprint) throws Exception {
        String version = requiredVersion(load(sprint, race.getId()));
        String table = sprint ? "sprint" : "result";
        tx.executeWithoutResult(status -> {
            List<Map<String, Object>> rows = jdbc.queryForList("select * from " + table + " where race_id=? order by id desc", race.getId());
            jdbc.update("delete from " + table + " where race_id=?", race.getId());
            for (Map<String, Object> row : rows) {
                row.remove("ID");
                jdbc.update("insert into " + table + " (" + String.join(",", row.keySet()) + ") values ("
                        + String.join(",", Collections.nCopies(row.size(), "?")) + ")", row.values().toArray());
            }
            jdbc.update("update cache set version=version+1");
            // Same race, other result type, and another race must not affect this form's version.
            String other = sprint ? "result" : "sprint";
            jdbc.update("update " + other + " set position_id=null where race_id=?", race.getId());
            jdbc.update("insert into " + table + " (race_id,driver_id,position_id" + (sprint ? "" : ",fastlap,pole")
                    + ") values (?,?,?" + (sprint ? "" : ",0,0") + ")", next.getId(), ana.getId(), sprint ? sprintFirst.getId() : first.getId());
        });
        assertThat(requiredVersion(load(sprint, race.getId()))).isEqualTo(version);
    }

    @ParameterizedTest
    @CsvSource({"false,missing", "false,stale", "false,blank", "true,missing", "true,stale", "true,blank"})
    void missingOrStaleVersionRejectsTheWholeWriteWithoutPublishing(boolean sprint, String precondition) throws Exception {
        String version = loadedVersion(sprint);
        if (precondition.equals("stale")) changeStoredRow(sprint, "position");
        var before = snapshot();
        var response = save(sprint, precondition.equals("missing") ? null : precondition.equals("blank") ? " " : version).getResponse();
        assertAll(
                () -> assertThat(response.getStatus()).isEqualTo(409),
                () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("recarga"),
                () -> assertThat(snapshot()).as("including race, prices, points and publication version").isEqualTo(before));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void successfulSaveRefreshesVersionAndRejectsItsReuseButAllowsASecondFreshSave(boolean sprint) throws Exception {
        // Submit a real edit, not an idempotent resubmission.
        changeStoredRow(sprint, "retired");
        String before = requiredVersion(load(sprint, race.getId()));
        var firstSave = save(sprint, before);
        assertThat(firstSave.getResponse().getStatus()).isEqualTo(200);
        String after = requiredVersion(firstSave);
        assertThat(after).isEqualTo(requiredVersion(load(sprint, race.getId()))).isNotEqualTo(before);
        var savedState = snapshot();
        assertThat(save(sprint, before).getResponse().getStatus()).isEqualTo(409);
        assertThat(snapshot()).isEqualTo(savedState);
        assertThat(save(sprint, after).getResponse().getStatus()).isEqualTo(200);
        assertThat(requiredVersion(load(sprint, race.getId()))).isEqualTo(after);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deletingWithoutPreconditionStillWorksAndInvalidatesAnOpenForm(boolean sprint) throws Exception {
        String before = loadedVersion(sprint);
        var deleted = mvc.perform(delete(sprint ? "/sprints/delete" : "/results/delete")
                .param("raceId", race.getId().toString()).contentType(MediaType.APPLICATION_JSON)).andReturn();
        assertThat(deleted.getResponse().getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("select count(*) from " + (sprint ? "sprint" : "result") + " where race_id=?",
                Integer.class, race.getId())).isZero();
        var empty = snapshot();
        var stale = save(sprint, before).getResponse();
        assertAll(() -> assertThat(stale.getStatus()).isEqualTo(409), () -> assertThat(snapshot()).isEqualTo(empty));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(25)
    void twoConcurrentHttpSavesWithTheSameVersionHaveExactlyOneWinner(boolean sprint) throws Exception {
        // Both saves replace a retired result, so the first commit changes the hash.
        changeStoredRow(sprint, "retired");
        String version = requiredVersion(load(sprint, race.getId()));
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        Callable<MvcResult> submit = () -> {
            ready.countDown();
            if (!start.await(5, TimeUnit.SECONDS)) throw new AssertionError("Concurrent start timed out");
            return save(sprint, version);
        };
        Future<MvcResult> a = workers.submit(submit);
        Future<MvcResult> b = workers.submit(submit);
        try {
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<MvcResult> responses = List.of(a.get(10, TimeUnit.SECONDS), b.get(10, TimeUnit.SECONDS));
            assertThat(responses).extracting(response -> response.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
            MvcResult success = responses.stream().filter(response -> response.getResponse().getStatus() == 200).findFirst().orElseThrow();
            MvcResult conflict = responses.stream().filter(response -> response.getResponse().getStatus() == 409).findFirst().orElseThrow();
            assertAll(
                    () -> assertThat(requiredVersion(success)).isNotEqualTo(version).isEqualTo(requiredVersion(load(sprint, race.getId()))),
                    () -> assertThat(conflict.getResponse().getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("recarga"),
                    () -> assertThat(jdbc.queryForObject("select version from cache", Integer.class)).isEqualTo(41),
                    () -> assertThat(jdbc.queryForObject("select count(*) from " + (sprint ? "sprint" : "result")
                            + " where race_id=?", Integer.class, race.getId())).isEqualTo(2),
                    () -> assertThat(jdbc.queryForObject("select position_id from " + (sprint ? "sprint" : "result")
                            + " where race_id=? and driver_id=?", Long.class, race.getId(), ana.getId()))
                            .isEqualTo(sprint ? sprintFirst.getId() : first.getId()));
        } finally {
            start.countDown();
            workers.shutdownNow();
            assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(25)
    void preconditionIsCheckedAfterWaitingForRaceLockAndSeesTheCommittedWinner(boolean sprint) throws Exception {
        String version = loadedVersion(sprint);
        var expectedState = snapshot();
        expectedState.get(sprint ? "sprint" : "result").stream()
                .filter(row -> row.get("DRIVER_ID").equals(ana.getId()))
                .forEach(row -> row.put("POSITION_ID", sprint ? sprintSecond.getId() : second.getId()));
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        AtomicInteger holderSession = new AtomicInteger();
        Future<?> holder = workers.submit(() -> tx.executeWithoutResult(status -> {
            races.findByIdForUpdate(race.getId()).orElseThrow();
            holderSession.set(jdbc.queryForObject("select session_id()", Integer.class));
            changeStoredRow(sprint, "position");
            locked.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Lock release timed out");
            } catch (InterruptedException error) {
                Thread.currentThread().interrupt();
                throw new AssertionError(error);
            }
        }));
        Future<MvcResult> saver = null;
        try {
            assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
            saver = workers.submit(() -> { started.countDown(); return save(sprint, version); });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            boolean waiting = false;
            String blockedStatement = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!saver.isDone() && System.nanoTime() < deadline) {
                List<String> statements = jdbc.queryForList(
                        "select executing_statement from information_schema.sessions where blocker_id=?", String.class, holderSession.get());
                if (!statements.isEmpty()) { waiting = true; blockedStatement = statements.getFirst(); break; }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            // A finished HTTP error cannot masquerade as proof that the save took the race lock.
            if (saver.isDone()) assertThat(saver.get().getResponse().getStatus()).isEqualTo(409);
            assertThat(waiting).as("write must wait for the real race row lock before touching results/sprints").isTrue();
            assertThat(blockedStatement).as("wait on RaceRepository.findByIdForUpdate, before any result/sprint deletion")
                    .containsIgnoringCase("for update").containsPattern("(?is).*\\bfrom\\s+race\\b.*");
            release.countDown();
            holder.get(5, TimeUnit.SECONDS);
            var response = saver.get(5, TimeUnit.SECONDS).getResponse();
            assertAll(
                    () -> assertThat(response.getStatus()).isEqualTo(409),
                    () -> assertThat(response.getContentAsString(StandardCharsets.UTF_8)).containsIgnoringCase("recarga"),
                    () -> assertThat(snapshot()).as("the losing request changes nothing").isEqualTo(expectedState),
                    () -> assertThat(jdbc.queryForObject("select position_id from " + (sprint ? "sprint" : "result")
                            + " where race_id=? and driver_id=?", Long.class, race.getId(), ana.getId()))
                            .isEqualTo(sprint ? sprintSecond.getId() : second.getId()),
                    () -> assertThat(jdbc.queryForObject("select version from cache", Integer.class)).isEqualTo(40),
                    () -> assertThat(jdbc.queryForObject("select finished from race where id=?", Integer.class, race.getId())).isZero());
        } finally {
            release.countDown();
            try {
                holder.get(5, TimeUnit.SECONDS);
                if (saver != null) saver.get(5, TimeUnit.SECONDS);
            } finally {
                workers.shutdownNow();
                assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }
    }

    private MvcResult load(boolean sprint, long raceId) throws Exception {
        var response = mvc.perform(get(sprint ? "/sprints/race" : "/results/raceByPilots")
                .param("raceId", Long.toString(raceId))).andReturn();
        assertThat(response.getResponse().getStatus()).isEqualTo(200);
        return response;
    }

    private String requiredVersion(MvcResult response) {
        String version = response.getResponse().getHeader(VERSION);
        assertThat(version).as("server supplied " + VERSION).isNotBlank();
        return version;
    }

    private String loadedVersion(boolean sprint) throws Exception {
        // Missing header is tested separately; use an opaque fallback so rejection and
        // preservation tests reach the actual current write instead of failing in setup.
        return Objects.requireNonNullElse(load(sprint, race.getId()).getResponse().getHeader(VERSION), "baseline-without-version");
    }

    private MvcResult save(boolean sprint, String version) throws Exception {
        var request = put(sprint ? "/sprints/save" : "/races/close").contentType(MediaType.APPLICATION_JSON)
                .content(sprint ? sprintBody : closeBody);
        if (version != null) request.header(VERSION, version);
        return mvc.perform(request).andReturn();
    }

    private void changeStoredRow(boolean sprint, String change) {
        String column = switch (change) {
            case "position", "retired" -> "position_id";
            case "driver" -> "driver_id";
            default -> change;
        };
        Object value = switch (change) {
            case "position" -> sprint ? sprintSecond.getId() : second.getId();
            case "retired" -> null;
            case "driver" -> absent.getId();
            default -> 0;
        };
        jdbc.update("update " + (sprint ? "sprint" : "result") + " set " + column + "=? where race_id=? and driver_id=?",
                value, race.getId(), ana.getId());
    }

    private Map<String, List<Map<String, Object>>> snapshot() {
        Map<String, List<Map<String, Object>>> state = new LinkedHashMap<>();
        for (String table : STATE_TABLES) state.put(table, jdbc.queryForList("select * from " + table + " order by " + (table.equals("cache") ? "name" : "id")));
        return state;
    }

    private List<?> manualRows() {
        return List.of(jdbc.queryForList("select * from fantasy_price_driver where manual=true order by id"),
                jdbc.queryForList("select * from fantasy_price_team where manual=true order by id"));
    }

    private void mark(String table, long id, boolean manual) {
        jdbc.update("update " + table + " set manual=? where race_id=? and " + identityColumn(table) + "=?", manual, next.getId(), id);
    }

    private void assertPrice(String table, long id, int price, boolean manual) {
        assertThat(jdbc.queryForMap("select price,manual from " + table + " where race_id=? and " + identityColumn(table) + "=?", next.getId(), id))
                .containsEntry("PRICE", price).containsEntry("MANUAL", manual);
    }

    private String identityColumn(String table) { return table.equals("fantasy_price_driver") ? "driver_id" : "team_id"; }
    private <T> T persist(T entity) { em.persist(entity); return entity; }
}
