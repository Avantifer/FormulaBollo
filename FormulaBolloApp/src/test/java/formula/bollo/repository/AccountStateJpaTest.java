package formula.bollo.repository;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import jakarta.persistence.EntityManager;
import formula.bollo.entity.Account;

@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:account-state;MODE=MariaDB;NON_KEYWORDS=YEAR",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.sql.init.mode=never"
}, showSql = false)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class AccountStateJpaTest {
    @Autowired EntityManager em;
    @Autowired AccountRepository accounts;

    @Test
    void newAccountsPersistUnconfirmedAndWithoutDeletionDate() {
        Account account = new Account();
        account.setUsername("ana");
        account.setEmail("ana@example.test");
        account.setPassword("hash");
        em.persist(account);
        em.flush();
        Object[] state = (Object[]) em.createNativeQuery(
                "SELECT email_confirmed, deleted_at FROM account WHERE id = :id", Object[].class)
                .setParameter("id", account.getId()).getSingleResult();
        assertThat(((Number) state[0]).intValue()).isZero();
        assertThat(state[1]).isNull();
    }
    @Test
    void savingAStaleAccountDoesNotResetTheTokenVersion() {
        Account account = new Account();
        account.setUsername("ana");
        account.setEmail("ana@example.test");
        account.setPassword("hash");
        accounts.saveAndFlush(account);
        Number initialVersion = (Number) em.createNativeQuery("SELECT token_version FROM account WHERE id = :id")
                .setParameter("id", account.getId()).getSingleResult();
        assertThat(initialVersion.intValue()).isZero();
        em.detach(account);
        assertThat(accounts.incrementTokenVersion("ana")).isEqualTo(1);
        assertThat(accounts.incrementTokenVersion("ana")).isEqualTo(1);
        assertThat(accounts.incrementTokenVersion("missing")).isZero();
        account.setEmailConfirmed(true);
        accounts.saveAndFlush(account);
        em.clear();
        Number version = (Number) em.createNativeQuery("SELECT token_version FROM account WHERE id = :id")
                .setParameter("id", account.getId()).getSingleResult();
        assertThat(version.intValue()).isEqualTo(2);
        assertThat(accounts.findById(account.getId()).orElseThrow().isEmailConfirmed()).isTrue();
    }
}
