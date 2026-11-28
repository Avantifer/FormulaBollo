package formula.bollo.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.jpa.repository.Query;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.controller.SeasonController;
import formula.bollo.entity.*;
import formula.bollo.impl.SeasonImpl;
import formula.bollo.mapper.SeasonMapper;
import jakarta.persistence.EntityManager;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:season-lists;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver", "spring.datasource.username=sa",
        "spring.datasource.password=", "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SeasonListsContractJpaTest {
    @Autowired EntityManager em;
    @Autowired SeasonRepository seasons;

    @ParameterizedTest
    @ValueSource(strings = {"Driver", "Team"})
    void httpListsEachMatchingSeasonOnceInNumberOrderRatherThanInsertionOrder(String kind) throws Exception {
        for (int number : new int[] {9, 2, 6}) {
            Season season = persist(new Season(null, "Season " + number, number, 2020 + number));
            // A transfer duplicates the driver name; duplicated historical team rows must not duplicate seasons either.
            Team first = persist(new Team(null, "Shared", "", "", season));
            Team other = persist(new Team(null, "Shared", "", "", season));
            persist(new Driver(null, "Shared", 1, "", season, first));
            persist(new Driver(null, "Shared", 2, "", season, other));
        }
        persist(new Season(null, "No match", 1, 2021));
        em.flush();
        em.clear();
        var mvc = MockMvcBuilders.standaloneSetup(new SeasonController(seasons,
                new SeasonImpl(Mappers.getMapper(SeasonMapper.class)))).build();
        mvc.perform(get("/seasons/by" + kind + "Name").param(kind.toLowerCase() + "Name", "Shared"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].number").value(org.hamcrest.Matchers.contains(2, 6, 9)));
        mvc.perform(get("/seasons/by" + kind + "Name").param(kind.toLowerCase() + "Name", "Unknown"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Driver", "Team"})
    void queryUsesExistsAndAnExplicitNumberOrderForMariaDb(String kind) throws Exception {
        // This query shape is an explicit portability requirement; H2 cannot prove MariaDB compatibility.
        String query = SeasonRepository.class.getMethod("findSeasonsBy" + kind + "Name", String.class)
                .getAnnotation(Query.class).value().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        assertAll(
                () -> assertThat(query).containsPattern("\\bexists\\s*\\("),
                () -> assertThat(query).doesNotContain("distinct"),
                () -> assertThat(query).containsPattern("order by \\w+\\.number(?: asc)?\\s*$"));
    }

    private <T> T persist(T entity) { em.persist(entity); return entity; }
}
