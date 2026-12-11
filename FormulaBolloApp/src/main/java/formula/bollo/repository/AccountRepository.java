package formula.bollo.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Repository;

import formula.bollo.entity.Account;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {
    List<Account> findByUsername(String username); 
    List<Account> findByEmail(String email);

    @Modifying
    @Transactional
    @Query("UPDATE Account a SET a.tokenVersion = a.tokenVersion + 1 WHERE a.username = :username")
    int incrementTokenVersion(String username);

    @Modifying
    @Transactional
    @Query("UPDATE Account a SET a.tokenVersion = a.tokenVersion + 1 WHERE a.username = :username AND a.tokenVersion = :version")
    int incrementTokenVersionIfCurrent(String username, int version);

    @Modifying
    @Transactional
    @Query("UPDATE Account a SET a.confirmationResends = a.confirmationResends + 1 "
            + "WHERE a.id = :id AND a.confirmationResends < 5 AND a.emailConfirmed = false AND a.deletedAt IS NULL")
    int claimConfirmationResend(Long id);

    @Modifying
    @Transactional
    @Query("UPDATE Account a SET a.confirmationResends = a.confirmationResends - 1 "
            + "WHERE a.id = :id AND a.confirmationResends > 0")
    int releaseConfirmationResend(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Account a WHERE a.username = :username")
    List<Account> findByUsernameForUpdate(String username);
}
