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
}
