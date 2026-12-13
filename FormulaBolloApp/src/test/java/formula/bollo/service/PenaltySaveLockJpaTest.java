package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.Driver;
import formula.bollo.entity.Penalty;
import formula.bollo.entity.PenaltySeverity;
import formula.bollo.entity.Race;
import formula.bollo.entity.Season;
import formula.bollo.entity.Team;
import formula.bollo.mapper.PenaltyMapper;
import formula.bollo.model.PenaltyDTO;
import formula.bollo.repository.PenaltyRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:penalty-save-lock;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR;LOCK_TIMEOUT=10000",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PenaltyService.class, PenaltySaveLockJpaTest.MappersConfig.class})
@Execution(ExecutionMode.SAME_THREAD)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Timeout(value = 20, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class PenaltySaveLockJpaTest {
    @TestConfiguration
    static class MappersConfig {
        @Bean PenaltyMapper penaltyMapper() { return Mappers.getMapper(PenaltyMapper.class); }
    }

    @Autowired EntityManager em;
    @Autowired PenaltyService service;
    @Autowired PenaltyMapper mapper;
    @Autowired PenaltyRepository penalties;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;

    private PenaltyDTO replacement;
    private int driverId;
    private int raceId;
    private int severityId;

    @BeforeEach
    void seedCommittedGroup() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Season season = persist(new Season(null, "Season", 1, 2026));
            Team team = persist(new Team(null, "Team", "", "", season));
            Driver driver = persist(new Driver(null, "Ana", 1, "", season, team));
            Race race = persist(new Race(null, "GP", "", "",
                    LocalDateTime.of(2026, 1, 1, 12, 0), season, 1));
            PenaltySeverity severity = persist(new PenaltySeverity(null, "Grave"));
            Penalty stored = persist(new Penalty(null, race, driver, "Original reason.", severity, season));
            em.flush();
            replacement = mapper.penaltyToPenaltyDTO(stored);
            replacement.setId(null);
            replacement.setReason("Replacement reason.");
            driverId = Math.toIntExact(driver.getId());
            raceId = Math.toIntExact(race.getId());
            severityId = Math.toIntExact(severity.getId());
        });
    }

    @AfterEach
    void cleanCommittedFixtures() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            em.createQuery("delete from Penalty").executeUpdate();
            em.createQuery("delete from Race").executeUpdate();
            em.createQuery("delete from Driver").executeUpdate();
            em.createQuery("delete from Team").executeUpdate();
            em.createQuery("delete from PenaltySeverity").executeUpdate();
            em.createQuery("delete from Season").executeUpdate();
        });
    }

    @Test
    void replacementWaitsForPessimisticWriteLockOnRaceBeforeChangingPenalties() throws Exception {
        assertSaveWaitsForRaceLock(List.of(replacement));
    }

    @Test
    void emptyListDeleteWaitsForPessimisticWriteLockOnRaceBeforeChangingPenalties() throws Exception {
        assertSaveWaitsForRaceLock(List.of());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nonexistentSeverityReturns400WithoutChangingStoredPenalties(boolean empty) {
        int missingSeverityId = severityId + 1000;
        replacement.getPenaltySeverity().setId((long) missingSeverityId);

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.savePenalties(empty ? List.of() : List.of(replacement),
                        driverId, raceId, missingSeverityId));

        assertThat(error.getStatusCode().value()).isEqualTo(400);
        assertThat(error.getReason()).isEqualTo("No se ha encontrado la severidad de la penalización");
        assertThat(penalties.findByRaceId((long) raceId)).extracting(Penalty::getReason)
                .containsExactly("Original reason.");
    }

    private void assertSaveWaitsForRaceLock(List<PenaltyDTO> input) throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch saving = new CountDownLatch(1);
        AtomicInteger holderSession = new AtomicInteger();
        AtomicInteger saverSession = new AtomicInteger();
        Future<?> holder = workers.submit(() -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    holderSession.set(jdbc.queryForObject("select session_id()", Integer.class));
                    em.find(Race.class, (long) raceId, LockModeType.PESSIMISTIC_WRITE);
                    locked.countDown();
                    try {
                        if (!release.await(10, TimeUnit.SECONDS)) {
                            throw new AssertionError("Race lock was not released within the test deadline");
                        }
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError("Race lock holder interrupted", error);
                    }
                }));
        Future<?> save = null;
        try {
            assertThat(locked.await(5, TimeUnit.SECONDS)).as("Holder acquired the race lock").isTrue();
            save = workers.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                saverSession.set(jdbc.queryForObject("select session_id()", Integer.class));
                saving.countDown();
                service.savePenalties(input, driverId, raceId, severityId);
            }));
            assertThat(saving.await(5, TimeUnit.SECONDS)).as("Save entered its own real transaction").isTrue();
            assertThat(saverSession.get()).isNotEqualTo(holderSession.get());

            // Observe an actual DB lock wait, rather than assuming a slow thread is blocked.
            boolean waitingForHolder = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!save.isDone() && System.nanoTime() < deadline) {
                Integer blocker = jdbc.queryForObject(
                        "select blocker_id from information_schema.sessions where session_id = ?",
                        Integer.class, saverSession.get());
                if (blocker != null && blocker == holderSession.get()) {
                    waitingForHolder = true;
                    break;
                }
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
            }
            // Propagate worker exceptions: a failed save must not masquerade as a lock regression.
            if (save.isDone()) save.get(1, TimeUnit.SECONDS);
            assertThat(waitingForHolder)
                    .as("savePenalties must wait for the held PESSIMISTIC_WRITE race lock before completing")
                    .isTrue();
            assertThat(save.isDone()).as("Save cannot complete while the race is locked").isFalse();
            assertThat(penalties.findByRaceId((long) raceId)).extracting(Penalty::getReason)
                    .containsExactly("Original reason.");
        } finally {
            release.countDown();
            try {
                holder.get(5, TimeUnit.SECONDS);
                if (save != null) save.get(5, TimeUnit.SECONDS);
            } finally {
                workers.shutdownNow();
                assertThat(workers.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
        }

        // These repository reads happen after both transactions have committed.
        if (input.isEmpty()) {
            assertThat(penalties.findByRaceId((long) raceId)).isEmpty();
        } else {
            assertThat(penalties.findByRaceId((long) raceId)).extracting(Penalty::getReason)
                    .containsExactly("Replacement reason.");
        }
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }
}
