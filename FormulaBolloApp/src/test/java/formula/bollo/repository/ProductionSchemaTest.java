package formula.bollo.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.annotation.Rollback;

import formula.bollo.entity.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;

/** Requiere MariaDB desechable con production_schema.sql, V002, V003, V005, V006, V007 y V008. */
@EnabledIfEnvironmentVariable(named = "PRODUCTION_SCHEMA_JDBC_URL", matches = ".+")
@DataJpaTest(properties = {
        "spring.datasource.url=${PRODUCTION_SCHEMA_JDBC_URL}",
        "spring.datasource.username=${PRODUCTION_SCHEMA_USER:}",
        "spring.datasource.password=${PRODUCTION_SCHEMA_PASSWORD:}",
        "spring.datasource.driver-class-name=org.mariadb.jdbc.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.MariaDBDialect",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.jpa.generate-ddl=false",
        "spring.jpa.properties.jakarta.persistence.schema-generation.scripts.action=none",
        "spring.sql.init.mode=never",
        "spring.flyway.enabled=false",
        "spring.liquibase.enabled=false"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Execution(ExecutionMode.SAME_THREAD)
@Rollback
class ProductionSchemaTest {
    @Autowired EntityManager em;
    @Autowired ResultRepository results;
    @Autowired AccountRepository accounts;
    @Autowired FantasyPointsDriverRepository driverPoints;
    @Autowired RaceRepository races;

    @Test
    void allEntitiesCanBeSelectedFromProductionSchema() {
        assertThat(em.getMetamodel().getEntities()).isNotEmpty();
        for (EntityType<?> entity : em.getMetamodel().getEntities()) {
            em.createQuery("select e from " + entity.getName() + " e", entity.getJavaType())
                    .getResultList();
        }
    }

    @Test
    void seasonYearCacheVersionAndAccountAdminRoundTrip() {
        // JDBC tolerates cache.version SMALLINT vs Integer and season.year VARCHAR(4) vs int.
        String token = UUID.randomUUID().toString().replace("-", "");
        Season season = new Season(null, "Schema test", 1, 2026);
        Cache cache = new Cache(token.substring(0, 20), 123);
        Account account = new Account(null, token.substring(0, 25), "hash", 1,
                token + "@example.test", true, null, 0, 0);
        em.persist(season);
        em.persist(cache);
        em.persist(account);
        em.flush();
        em.clear();

        Season reloadedSeason = em.find(Season.class, season.getId());
        Cache reloadedCache = em.find(Cache.class, cache.getName());
        Account reloadedAccount = em.find(Account.class, account.getId());
        assertThat(reloadedSeason).isNotNull();
        assertThat(reloadedSeason.getYear()).isEqualTo(2026);
        assertThat(reloadedCache).isNotNull();
        assertThat(reloadedCache.getVersion()).isEqualTo(123);
        assertThat(reloadedAccount).isNotNull();
        assertThat(reloadedAccount.getAdmin()).isEqualTo(1);
    }

    @Test
    void duplicateResultForSameRaceAndDriverIsRejected() {
        // Optional season/team/position need no fixtures; all NOT NULL fields are supplied.
        Race race = new Race(null, "Schema test", "", "",
                LocalDateTime.of(2026, 1, 1, 12, 0), null, 0);
        Driver driver = new Driver(null, "Schema test", 1, null, null, null);
        em.persist(race);
        em.persist(driver);
        em.flush();
        results.saveAndFlush(new Result(null, race, driver, null, 0, 0));

        assertThrows(DataIntegrityViolationException.class,
                () -> results.saveAndFlush(new Result(null, race, driver, null, 1, 1)));
        // DataJpaTest rolls back this transaction, including the first result and fixtures.
    }

    @Test
    void duplicateAccountEmailIsRejected() {
        String token = UUID.randomUUID().toString().replace("-", "");
        String email = token + "@example.test";
        accounts.saveAndFlush(new Account(null, "a" + token.substring(0, 24), "hash", 0, email, true, null, 0, 0));

        // A different username and generated id rule out other unique constraints.
        assertThrows(DataIntegrityViolationException.class,
                () -> accounts.saveAndFlush(new Account(null, "b" + token.substring(0, 24),
                        "hash", 0, email, true, null, 0, 0)));
    }

    @Test
    void accountEmailDifferingOnlyInCaseIsRejected() {
        String token = UUID.randomUUID().toString().replace("-", "");
        String email = "Case" + token + "@example.test";
        accounts.saveAndFlush(new Account(null, "a" + token.substring(0, 24),
                "hash", 0, email, true, null, 0, 0));

        // Distinct username: only the case-insensitive email key can conflict.
        assertThrows(DataIntegrityViolationException.class,
                () -> accounts.saveAndFlush(new Account(null, "b" + token.substring(0, 24),
                        "hash", 0, email.toUpperCase(Locale.ROOT), true, null, 0, 0)));
    }

    @Test
    void accountUsernameDifferingOnlyInCaseIsRejected() {
        String token = UUID.randomUUID().toString().replace("-", "");
        String username = "Case" + token.substring(0, 21);
        accounts.saveAndFlush(new Account(null, username, "hash", 0,
                "a" + token + "@example.test", true, null, 0, 0));

        // Distinct email: only the case-insensitive username key can conflict.
        assertThrows(DataIntegrityViolationException.class,
                () -> accounts.saveAndFlush(new Account(null, username.toUpperCase(Locale.ROOT),
                        "hash", 0, "b" + token + "@example.test", true, null, 0, 0)));
    }

    @Test
    void sprintAndPenaltyRoundTrip() {
        String token = UUID.randomUUID().toString().replace("-", "");
        // Production uses VARCHAR(12), INT and VARCHAR(4), respectively.
        Season season = new Season(null, token.substring(0, 12),
                Math.floorMod(UUID.randomUUID().hashCode(), Integer.MAX_VALUE), 2026);
        Race race = new Race(null, token, "flag.png", "circuit.png",
                LocalDateTime.of(2026, 1, 1, 12, 0, 0, 123456000), season, 1);
        Driver driver = new Driver(null, token, 42, "driver.png", season, null);
        SprintPosition position = new SprintPosition(null, 2, 7);
        PenaltySeverity severity = new PenaltySeverity(null, token.substring(0, 5));
        em.persist(season);
        em.persist(race);
        em.persist(driver);
        em.persist(position);
        em.persist(severity);
        Sprint sprint = new Sprint(null, race, driver, position);
        Penalty penalty = new Penalty(null, race, driver, "Reason " + token, severity, season);
        em.persist(sprint);
        em.persist(penalty);
        em.flush();
        em.clear();

        Sprint reloadedSprint = em.find(Sprint.class, sprint.getId());
        assertThat(reloadedSprint).isNotNull();
        assertThat(reloadedSprint.getId()).isEqualTo(sprint.getId());
        assertThat(reloadedSprint.getRace().getId()).isEqualTo(race.getId());
        assertThat(reloadedSprint.getDriver().getId()).isEqualTo(driver.getId());
        assertThat(reloadedSprint.getPosition().getId()).isEqualTo(position.getId());
        assertThat(reloadedSprint.getPosition().getPositionNumber()).isEqualTo(2);
        assertThat(reloadedSprint.getPosition().getPoints()).isEqualTo(7);

        Penalty reloadedPenalty = em.find(Penalty.class, penalty.getId());
        assertThat(reloadedPenalty).isNotNull();
        assertThat(reloadedPenalty.getId()).isEqualTo(penalty.getId());
        assertThat(reloadedPenalty.getRace().getId()).isEqualTo(race.getId());
        assertThat(reloadedPenalty.getDriver().getId()).isEqualTo(driver.getId());
        assertThat(reloadedPenalty.getReason()).isEqualTo(penalty.getReason());
        assertThat(reloadedPenalty.getPenaltySeverity().getId()).isEqualTo(severity.getId());
        assertThat(reloadedPenalty.getPenaltySeverity().getSeverity()).isEqualTo(severity.getSeverity());
        assertThat(reloadedPenalty.getSeason().getId()).isEqualTo(season.getId());
    }

    @Test
    void fantasyElectionRoundTrip() {
        String token = UUID.randomUUID().toString().replace("-", "");
        Account account = new Account(null, token.substring(0, 25), "hash", 0,
                token + "@example.test", true, null, 0, 0);
        Race race = new Race(null, token, "flag.png", "circuit.png",
                LocalDateTime.of(2026, 1, 1, 12, 0), null, 0);
        Team teamOne = new Team(null, "One " + token, "car-one.png", "logo-one.png", null);
        Team teamTwo = new Team(null, "Two " + token, "car-two.png", "logo-two.png", null);
        Driver driverOne = new Driver(null, "One " + token, 11, "one.png", null, teamOne);
        Driver driverTwo = new Driver(null, "Two " + token, 22, "two.png", null, teamOne);
        Driver driverThree = new Driver(null, "Three " + token, 33, "three.png", null, teamTwo);
        em.persist(account);
        em.persist(race);
        em.persist(teamOne);
        em.persist(teamTwo);
        em.persist(driverOne);
        em.persist(driverTwo);
        em.persist(driverThree);
        // Distinct picks expose swapped driver/team column mappings.
        FantasyElection election = new FantasyElection(null, account, driverOne, driverTwo,
                driverThree, teamOne, teamTwo, race);
        em.persist(election);
        em.flush();
        em.clear();

        FantasyElection reloaded = em.find(FantasyElection.class, election.getId());
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getId()).isEqualTo(election.getId());
        assertThat(reloaded.getAccount().getId()).isEqualTo(account.getId());
        assertThat(reloaded.getDriverOne().getId()).isEqualTo(driverOne.getId());
        assertThat(reloaded.getDriverTwo().getId()).isEqualTo(driverTwo.getId());
        assertThat(reloaded.getDriverThree().getId()).isEqualTo(driverThree.getId());
        assertThat(reloaded.getTeamOne().getId()).isEqualTo(teamOne.getId());
        assertThat(reloaded.getTeamTwo().getId()).isEqualTo(teamTwo.getId());
        assertThat(reloaded.getRace().getId()).isEqualTo(race.getId());
        Team reloadedTeam = em.find(Team.class, teamOne.getId());
        assertThat(reloadedTeam).isNotNull();
        assertThat(reloadedTeam.getId()).isEqualTo(teamOne.getId());
        assertThat(reloadedTeam.getName()).isEqualTo(teamOne.getName());
        assertThat(reloadedTeam.getCarImage()).isEqualTo(teamOne.getCarImage());
        assertThat(reloadedTeam.getLogoImage()).isEqualTo(teamOne.getLogoImage());
        assertThat(reloadedTeam.getSeason()).isNull();
    }

    @Test
    void fantasyTeamPointsAndDriverTeamPricesRoundTrip() {
        String token = UUID.randomUUID().toString().replace("-", "");
        Race race = new Race(null, token, "flag.png", "circuit.png",
                LocalDateTime.of(2026, 1, 1, 12, 0), null, 0);
        Team team = new Team(null, token, "car.png", "logo.png", null);
        Driver driver = new Driver(null, token, 44, "driver.png", null, team);
        em.persist(race);
        em.persist(team);
        em.persist(driver);
        FantasyPointsTeam points = new FantasyPointsTeam(null, team, race, 37);
        FantasyPriceDriver driverPrice = new FantasyPriceDriver(null, driver, race, 123456789);
        FantasyPriceTeam teamPrice = new FantasyPriceTeam(null, team, race, 234567890);
        driverPrice.setManual(true);
        teamPrice.setManual(true);
        em.persist(points);
        em.persist(driverPrice);
        em.persist(teamPrice);
        em.flush();
        em.clear();

        FantasyPointsTeam reloadedPoints = em.find(FantasyPointsTeam.class, points.getId());
        assertThat(reloadedPoints).isNotNull();
        assertThat(reloadedPoints.getId()).isEqualTo(points.getId());
        assertThat(reloadedPoints.getTeam().getId()).isEqualTo(team.getId());
        assertThat(reloadedPoints.getRace().getId()).isEqualTo(race.getId());
        assertThat(reloadedPoints.getPoints()).isEqualTo(37);

        FantasyPriceDriver reloadedDriverPrice = em.find(FantasyPriceDriver.class, driverPrice.getId());
        assertThat(reloadedDriverPrice).isNotNull();
        assertThat(reloadedDriverPrice.getId()).isEqualTo(driverPrice.getId());
        assertThat(reloadedDriverPrice.getDriver().getId()).isEqualTo(driver.getId());
        assertThat(reloadedDriverPrice.getRace().getId()).isEqualTo(race.getId());
        assertThat(reloadedDriverPrice.getPrice()).isEqualTo(123456789);
        assertThat(reloadedDriverPrice.isManual()).isTrue();

        FantasyPriceTeam reloadedTeamPrice = em.find(FantasyPriceTeam.class, teamPrice.getId());
        assertThat(reloadedTeamPrice).isNotNull();
        assertThat(reloadedTeamPrice.getId()).isEqualTo(teamPrice.getId());
        assertThat(reloadedTeamPrice.getTeam().getId()).isEqualTo(team.getId());
        assertThat(reloadedTeamPrice.getRace().getId()).isEqualTo(race.getId());
        assertThat(reloadedTeamPrice.getPrice()).isEqualTo(234567890);
        assertThat(reloadedTeamPrice.isManual()).isTrue();
        reloadedDriverPrice.setManual(false);
        reloadedTeamPrice.setManual(false);
        em.flush();
        em.clear();
        assertThat(em.find(FantasyPriceDriver.class, driverPrice.getId()).isManual()).isFalse();
        assertThat(em.find(FantasyPriceTeam.class, teamPrice.getId()).isManual()).isFalse();
    }

    @Test
    void duplicateFantasyPointsForSameRaceAndDriverIsRejected() {
        Race race = new Race(null, "Fantasy test", "", "",
                LocalDateTime.of(2026, 1, 1, 12, 0), null, 0);
        Driver driver = new Driver(null, "Fantasy test", 1, null, null, null);
        em.persist(race);
        em.persist(driver);
        em.flush();
        driverPoints.saveAndFlush(new FantasyPointsDriver(null, driver, race, 10));

        assertThrows(DataIntegrityViolationException.class,
                () -> driverPoints.saveAndFlush(new FantasyPointsDriver(null, driver, race, 20)));
    }

    @Test
    void duplicateRaceNameInSameSeasonIsRejected() {
        Season season = new Season(null, "Race test", 1, 2026);
        em.persist(season);
        Race race = new Race(null, "Same name", "", "",
                LocalDateTime.of(2026, 1, 1, 12, 0), season, 0);
        races.saveAndFlush(race);

        assertThrows(DataIntegrityViolationException.class,
                () -> races.saveAndFlush(new Race(null, race.getName(), "", "",
                        race.getDateStart().plusDays(7), season, 0)));
    }
}
