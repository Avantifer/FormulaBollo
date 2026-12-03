package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mapstruct.factory.Mappers;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.*;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.mapper.FantasyElectionMapper;
import formula.bollo.model.FantasyElectionDTO;
import formula.bollo.repository.*;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:election-rollback;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Execution(ExecutionMode.SAME_THREAD)
class FantasyElectionRollbackJpaTest {
    @Autowired EntityManager em;
    @Autowired PlatformTransactionManager transactions;
    @Autowired AccountRepository accounts;
    @Autowired RaceRepository races;
    @Autowired FantasyElectionRepository elections;
    @Autowired FantasyPriceDriverRepository driverPrices;
    @Autowired FantasyPriceTeamRepository teamPrices;
    private final FantasyElectionMapper mapper = Mappers.getMapper(FantasyElectionMapper.class);
    private FantasyElectionDTO replacement;
    private FantasyElection original;

    @BeforeEach
    void seedCommittedElectionAndAffordablePrices() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            Season season = persist(new Season(null, "Season", 1, 2026));
            Team firstTeam = persist(new Team(null, "One", "", "", season));
            Team secondTeam = persist(new Team(null, "Two", "", "", season));
            Driver one = persist(new Driver(null, "Ana", 1, "", season, firstTeam));
            Driver two = persist(new Driver(null, "Bea", 2, "", season, firstTeam));
            Driver three = persist(new Driver(null, "Cris", 3, "", season, secondTeam));
            Race race = persist(new Race(null, "GP", "", "", LocalDateTime.of(2026, 6, 1, 12, 0), season, 0));
            Account account = persist(new Account(null, "ana", "hash", 0, "ana@example.com", true, null, 0, 0));
            for (Driver driver : List.of(one, two, three)) {
                persist(new FantasyPriceDriver(null, driver, race, 1_000_000));
            }
            for (Team team : List.of(firstTeam, secondTeam)) {
                persist(new FantasyPriceTeam(null, team, race, 1_000_000));
            }
            original = persist(new FantasyElection(null, account, one, two, three, firstTeam, secondTeam, race));
            em.flush();
            replacement = mapper.fantasyElectionToFantasyElectionDTO(original);
            var previousOne = replacement.getDriverOne();
            replacement.setDriverOne(replacement.getDriverTwo());
            replacement.setDriverTwo(previousOne);
        });
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void lateFailureRollsBackElectionCreationOrReplacement(boolean create, boolean concurrency) {
        if (create) elections.deleteById(original.getId());
        FantasyElectionRepository failing = mock(FantasyElectionRepository.class, invocation -> {
            Object value = delegatesTo(elections).answer(invocation);
            if (invocation.getMethod().getName().equals("saveAndFlush")) {
                // Fail after real SQL has written the changed picks, inside the service transaction.
                if (concurrency) throw new ConcurrencyFailureException("Late concurrent write");
                throw new DataIntegrityViolationException("Late constraint violation");
            }
            return value;
        });
        FantasyElectionService target = new FantasyElectionService(accounts, races, failing, driverPrices,
                teamPrices, mapper, Mappers.getMapper(AccountMapper.class),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC), true);
        ProxyFactory proxy = new ProxyFactory(target);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
        FantasyElectionService service = (FantasyElectionService) proxy.getProxy();

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> service.saveFantasyElection(replacement, "ana"));
        assertThat(error.getStatusCode().value()).isEqualTo(409);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            em.clear();
            if (create) {
                assertThat(elections.findAll()).isEmpty();
            } else {
                assertThat(elections.findAll()).singleElement().satisfies(saved -> {
                    assertThat(saved.getId()).isEqualTo(original.getId());
                    assertThat(saved.getDriverOne().getId()).isEqualTo(original.getDriverOne().getId());
                    assertThat(saved.getDriverTwo().getId()).isEqualTo(original.getDriverTwo().getId());
                    assertThat(saved.getDriverThree().getId()).isEqualTo(original.getDriverThree().getId());
                    assertThat(saved.getTeamOne().getId()).isEqualTo(original.getTeamOne().getId());
                    assertThat(saved.getTeamTwo().getId()).isEqualTo(original.getTeamTwo().getId());
                });
            }
        });
    }

    @AfterEach
    void cleanCommittedFixtures() {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (String entity : List.of("FantasyElection", "FantasyPriceDriver", "FantasyPriceTeam",
                    "Account", "Driver", "Team", "Race", "Season")) {
                em.createQuery("delete from " + entity).executeUpdate();
            }
        });
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }
}
