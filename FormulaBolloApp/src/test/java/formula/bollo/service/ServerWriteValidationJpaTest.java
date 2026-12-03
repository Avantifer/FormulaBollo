package formula.bollo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.entity.*;
import formula.bollo.mapper.*;
import formula.bollo.model.*;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.SprintRepository;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:server-write-validation;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ResultService.class, SprintService.class, ResultsVersionService.class, PenaltyService.class,
        RaceService.class, ServerWriteValidationJpaTest.MappersConfig.class})
class ServerWriteValidationJpaTest {
    @TestConfiguration
    static class MappersConfig {
        @Bean ResultMapper resultMapper() { return Mappers.getMapper(ResultMapper.class); }
        @Bean SprintMapper sprintMapper() { return Mappers.getMapper(SprintMapper.class); }
        @Bean DriverMapper driverMapper() { return Mappers.getMapper(DriverMapper.class); }
        @Bean PenaltyMapper penaltyMapper() { return Mappers.getMapper(PenaltyMapper.class); }
        @Bean RaceMapper raceMapper() { return Mappers.getMapper(RaceMapper.class); }
        @Bean SeasonMapper seasonMapper() { return Mappers.getMapper(SeasonMapper.class); }
    }

    @Autowired EntityManager em;
    @Autowired ResultService results;
    @Autowired SprintService sprints;
    @Autowired PenaltyService penalties;
    @Autowired RaceService races;
    @Autowired ResultsVersionService versions;
    @Autowired ResultRepository resultRows;
    @Autowired SprintRepository sprintRows;

    private Season season;
    private Season otherSeason;
    private Race race;
    private Driver first;
    private Driver second;
    private Position winner;
    private SprintPosition sprintWinner;
    private PenaltySeverity severity;

    @Test
    void deletingSprintsRemovesOnlyTheTargetRaceAndIsIdempotent() {
        Race other = persist(new Race(null, "Other GP", "", "", race.getDateStart().plusDays(7), season, 0));
        Sprint retained = persist(new Sprint(null, other, second, sprintWinner));
        persist(new Sprint(null, race, second, sprintWinner));
        em.flush();
        Long retainedId = retained.getId();
        int targetId = race.getId().intValue();
        int otherId = other.getId().intValue();

        assertThat(sprints.deleteSprints(targetId).getStatusCode().value()).isEqualTo(200);
        em.flush();
        em.clear();
        assertThat(sprintRows.findByRaceId(targetId)).isEmpty();
        assertThat(sprintRows.findByRaceId(otherId)).extracting(Sprint::getId).containsExactly(retainedId);
        assertThat(resultRows.findByRaceId(targetId)).hasSize(1);

        assertThat(sprints.deleteSprints(targetId).getStatusCode().value()).isEqualTo(200);
        em.flush();
        em.clear();
        assertThat(sprintRows.findAll()).extracting(Sprint::getId).containsExactly(retainedId);
    }

    @Test
    void twoPenaltiesReplacePreviousGroupWithoutChangingOtherGroups() {
        Penalty untouched = persist(new Penalty(null, race, second, "Other driver", severity, season));
        persist(new Penalty(null, race, first, "Another original", severity, season));
        em.flush();
        Long untouchedId = untouched.getId();
        List<Long> oldIds = em.createQuery("from Penalty p where p.driver.id = :driver", Penalty.class)
                .setParameter("driver", first.getId()).getResultList().stream().map(Penalty::getId).toList();
        PenaltyDTO one = penalty();
        one.setReason("Collision.");
        PenaltyDTO two = penalty();
        two.setReason("Blue flags.");

        penalties.savePenalties(List.of(one, two), first.getId().intValue(), race.getId().intValue(), severity.getId().intValue());
        em.flush();
        em.clear();

        List<Penalty> saved = em.createQuery("from Penalty p where p.driver.id = :driver", Penalty.class)
                .setParameter("driver", first.getId()).getResultList();
        assertThat(saved).extracting(Penalty::getReason).containsExactlyInAnyOrder("Collision.", "Blue flags.");
        assertThat(saved).extracting(Penalty::getId).doesNotContainAnyElementsOf(oldIds);
        assertThat(saved).allSatisfy(row -> {
            assertThat(row.getRace().getId()).isEqualTo(race.getId());
            assertThat(row.getPenaltySeverity().getId()).isEqualTo(severity.getId());
            assertThat(row.getSeason().getId()).isEqualTo(season.getId());
        });
        assertThat(em.find(Penalty.class, untouchedId).getReason()).isEqualTo("Other driver");
        assertThat(em.createQuery("select count(p) from Penalty p", Long.class).getSingleResult()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"driver", "race", "severity", "season"})
    void mixedPenaltyBatchIsRejectedWithoutReplacingAnyRow(String mixed) {
        PenaltyDTO valid = penalty();
        PenaltyDTO invalid = penalty();
        switch (mixed) {
            case "driver" -> invalid.setDriver(driverDto(second));
            case "race" -> invalid.getRace().setId(Long.MAX_VALUE);
            case "severity" -> invalid.getPenaltySeverity().setId(Long.MAX_VALUE);
            case "season" -> invalid.setSeason(new SeasonDTO(otherSeason.getId(), "Other", 2, "2025"));
        }
        Long originalId = em.createQuery("from Penalty", Penalty.class).getSingleResult().getId();

        assertBadRequest(() -> penalties.savePenalties(List.of(valid, invalid), first.getId().intValue(),
                race.getId().intValue(), severity.getId().intValue()));
        em.flush();
        em.clear();
        assertOriginalPenalty();
        assertThat(em.createQuery("from Penalty", Penalty.class).getSingleResult().getId()).isEqualTo(originalId);
    }

    @BeforeEach
    void seed() {
        season = persist(new Season(null, "Season", 1, 2026));
        otherSeason = persist(new Season(null, "Other", 2, 2025));
        Team team = persist(new Team(null, "Team", "", "", season));
        first = persist(new Driver(null, "Ana", 1, "", season, team));
        second = persist(new Driver(null, "Bea", 2, "", season, team));
        race = persist(new Race(null, "GP", "", "", LocalDateTime.of(2026, 1, 1, 12, 0), season, 0));
        winner = persist(new Position(null, 1, 25));
        sprintWinner = persist(new SprintPosition(null, 1, 8));
        severity = persist(new PenaltySeverity(null, "Grave"));
        persist(new Result(null, race, first, winner, 0, 0));
        persist(new Sprint(null, race, first, sprintWinner));
        persist(new Penalty(null, race, first, "Original", severity, season));
        em.flush();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void differentPositionIdsWithSameStoredNumberAreRejectedBeforeReplacement(boolean sprint) {
        Position duplicate = persist(new Position(null, 1, 25));
        SprintPosition sprintDuplicate = persist(new SprintPosition(null, 1, 8));
        List<ResultDTO> batch = List.of(result(first, winner.getId()), result(second, duplicate.getId()));
        // Client numbers look distinct; the stored numbers are the authority.
        batch.getLast().getPosition().setPositionNumber(2);
        List<SprintDTO> sprintBatch = List.of(sprint(first, sprintWinner.getId()), sprint(second, sprintDuplicate.getId()));
        sprintBatch.getLast().getPosition().setPositionNumber(2);

        assertThat(sprint ? sprints.saveSprints(sprintBatch, version()).getStatusCode().value()
                : results.saveResults(batch).getStatusCode().value()).isEqualTo(400);
        assertOriginalResults();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void driverFromOtherSeasonDisguisedByDtoIsRejected(boolean sprint) {
        Driver outsider = persist(new Driver(null, "Other", 3, "", otherSeason, null));
        assertThat(sprint
                ? sprints.saveSprints(List.of(sprint(outsider, sprintWinner.getId())), version()).getStatusCode().value()
                : results.saveResults(List.of(result(outsider, winner.getId()))).getStatusCode().value()).isEqualTo(400);
        assertOriginalResults();
    }

    @ParameterizedTest
    @ValueSource(strings = {"race", "driver", "position"})
    void missingServerReferencesAreBadRequests(String missing) {
        ResultDTO result = result(first, winner.getId());
        SprintDTO sprint = sprint(first, sprintWinner.getId());
        switch (missing) {
            case "race" -> { result.getRace().setId(Long.MAX_VALUE); sprint.getRace().setId(Long.MAX_VALUE); }
            case "driver" -> { result.getDriver().setId(Long.MAX_VALUE); sprint.getDriver().setId(Long.MAX_VALUE); }
            case "position" -> { result.getPosition().setId(Long.MAX_VALUE); sprint.getPosition().setId(Long.MAX_VALUE); }
        }
        assertThat(results.saveResults(List.of(result)).getStatusCode().value()).isEqualTo(400);
        if (missing.equals("race")) {
            assertThat(assertThrows(ResponseStatusException.class,
                    () -> sprints.saveSprints(List.of(sprint), version())).getStatusCode().value()).isEqualTo(404);
        } else {
            assertThat(sprints.saveSprints(List.of(sprint), version()).getStatusCode().value()).isEqualTo(400);
        }
        assertOriginalResults();
    }

    @Test
    void savedAssociationsAndPointsComeFromServerInsteadOfDtoCopies() {
        ResultDTO input = result(first, winner.getId());
        input.getPosition().setPoints(999);
        input.getDriver().setName("Forged");
        assertThat(results.saveResults(List.of(input)).getStatusCode().value()).isEqualTo(200);
        Result stored = resultRows.findByRaceId(race.getId().intValue()).getFirst();
        assertThat(stored.getRace()).isSameAs(race);
        assertThat(stored.getDriver()).isSameAs(first);
        assertThat(stored.getPosition()).isSameAs(winner);
        assertThat(stored.getPosition().getPoints()).isEqualTo(25);

        SprintDTO sprint = sprint(first, sprintWinner.getId());
        sprint.getPosition().setPoints(999);
        assertThat(sprints.saveSprints(List.of(sprint), version()).getStatusCode().value()).isEqualTo(200);
        Sprint saved = sprintRows.findByRaceId(race.getId().intValue()).getFirst();
        assertThat(saved.getRace()).isSameAs(race);
        assertThat(saved.getDriver()).isSameAs(first);
        assertThat(saved.getPosition()).isSameAs(sprintWinner);
        assertThat(saved.getPosition().getPoints()).isEqualTo(8);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void positionIdExistingOnlyForAnotherKindOfSaveIsRejected(boolean sprint) {
        long unknownId = 1_000_000L;
        if (sprint) {
            em.createNativeQuery("INSERT INTO position (id, position_number, points) VALUES (?1, 2, 18)")
                    .setParameter(1, unknownId).executeUpdate();
        } else {
            em.createNativeQuery("INSERT INTO sprint_position (id, position_number, points) VALUES (?1, 2, 6)")
                    .setParameter(1, unknownId).executeUpdate();
        }
        assertThat(sprint
                ? sprints.saveSprints(List.of(sprint(first, unknownId)), version()).getStatusCode().value()
                : results.saveResults(List.of(result(first, unknownId))).getStatusCode().value()).isEqualTo(400);
        assertOriginalResults();
    }

    @Test
    void penaltyWithAnotherSeasonIsRejectedBeforeDeletingPreviousPenalties() {
        PenaltyDTO input = penalty();
        input.setSeason(new SeasonDTO(otherSeason.getId(), "Other", 2, "2025"));
        assertBadRequest(() -> penalties.savePenalties(List.of(input), first.getId().intValue(), race.getId().intValue(), severity.getId().intValue()));
        assertOriginalPenalty();
    }

    @Test
    void penaltyReplacementUsesRaceSeasonNumberAndServerAssociations() {
        PenaltyDTO input = penalty();
        input.getSeason().setNumber(999);
        penalties.savePenalties(List.of(input), first.getId().intValue(), race.getId().intValue(), severity.getId().intValue());
        List<Penalty> saved = em.createQuery("from Penalty", Penalty.class).getResultList();
        assertThat(saved).singleElement().satisfies(p -> {
            assertThat(p.getReason()).isEqualTo("Replacement");
            assertThat(p.getSeason()).isSameAs(season);
            assertThat(p.getRace()).isSameAs(race);
            assertThat(p.getDriver()).isSameAs(first);
        });
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void crossSeasonDriverCannotSaveOrClearPenalties(boolean empty) {
        first.setSeason(otherSeason);
        em.flush();
        assertBadRequest(() -> penalties.savePenalties(empty ? List.of() : List.of(penalty()),
                first.getId().intValue(), race.getId().intValue(), severity.getId().intValue()));
        assertOriginalPenalty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void saveRaceCannotChangeFinished(int finished) {
        race.setFinished(finished);
        em.flush();
        RaceDTO input = raceDto();
        input.setFinished(1 - finished);
        assertBadRequest(() -> races.saveRace(input));
        assertThat(race.getFinished()).isEqualTo(finished);
    }

    @Test
    void newRaceStartsPendingEvenWhenClientSendsFinished() {
        RaceDTO input = raceDto();
        input.setId(null);
        input.setName("New race");
        input.setFinished(1);
        assertThat(races.saveRace(input).getStatusCode().value()).isEqualTo(200);
        em.clear();
        assertThat(em.createQuery("from Race where name = 'New race'", Race.class).getSingleResult().getFinished()).isZero();
    }

    private void assertBadRequest(Runnable save) {
        assertThat(assertThrows(ResponseStatusException.class, save::run).getStatusCode().value()).isEqualTo(400);
    }

    private void assertOriginalResults() {
        assertThat(resultRows.findByRaceId(race.getId().intValue())).singleElement()
                .satisfies(row -> assertThat(row.getDriver().getId()).isEqualTo(first.getId()));
        assertThat(sprintRows.findByRaceId(race.getId().intValue())).singleElement()
                .satisfies(row -> assertThat(row.getDriver().getId()).isEqualTo(first.getId()));
    }

    private void assertOriginalPenalty() {
        assertThat(em.createQuery("from Penalty", Penalty.class).getResultList())
                .extracting(Penalty::getReason).containsExactly("Original");
    }

    private String version() { return versions.current(race.getId().intValue(), true); }
    private SeasonDTO seasonDto() { return new SeasonDTO(season.getId(), "Season", 1, "2026"); }
    private RaceDTO raceDto() { return new RaceDTO(race.getId(), "GP", "", "", race.getDateStart(), seasonDto(), race.getFinished()); }
    private DriverDTO driverDto(Driver driver) { return new DriverDTO(driver.getId(), "Client", 1, "", seasonDto(), null); }
    private ResultDTO result(Driver driver, Long positionId) {
        return new ResultDTO(null, raceDto(), driverDto(driver), new PositionDTO(positionId, 1, 0), 0, 0);
    }
    private SprintDTO sprint(Driver driver, Long positionId) {
        return new SprintDTO(null, raceDto(), driverDto(driver), new SprintPositionDTO(positionId, 1, 0));
    }
    private PenaltyDTO penalty() {
        return new PenaltyDTO(null, raceDto(), driverDto(first), "Replacement",
                new PenaltySeverityDTO(severity.getId(), "Grave"), seasonDto());
    }
    private <T> T persist(T entity) { em.persist(entity); return entity; }
}
