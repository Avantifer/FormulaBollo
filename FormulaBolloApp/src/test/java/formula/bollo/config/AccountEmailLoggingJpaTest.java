package formula.bollo.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.SQLException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;

import formula.bollo.entity.Account;
import formula.bollo.repository.AccountRepository;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-email-logging;MODE=MariaDB;DB_CLOSE_DELAY=-1;NON_KEYWORDS=YEAR",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ExtendWith(OutputCaptureExtension.class)
@Isolated
class AccountEmailLoggingJpaTest {
    @Autowired AccountRepository accounts;

    @Test
    void duplicateEmailDoesNotAppearInHibernateLogs(CapturedOutput output) {
        String email = "registration-collision@example.test";
        accounts.saveAndFlush(new Account(null, "first-user", "hash", 0, email, false, null, 0, 0));

        DataIntegrityViolationException failure = assertThrows(DataIntegrityViolationException.class,
                () -> accounts.saveAndFlush(new Account(null, "second-user", "hash", 0, email, false, null, 0, 0)));

        SQLException sqlFailure = assertInstanceOf(SQLException.class, failure.getMostSpecificCause());
        assertThat(sqlFailure.getSQLState()).isEqualTo("23505");
        assertThat(sqlFailure.getMessage()).containsIgnoringCase(email);

        // Keep logging levels inherited from the main application.properties.
        assertThat(output.getAll()).doesNotContainIgnoringCase(email);
    }
}
