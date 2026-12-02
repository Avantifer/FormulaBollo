package formula.bollo.model;

import java.util.Collection;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.User;

import formula.bollo.entity.Account;
import lombok.Getter;

@Getter
public class AccountUserDetails extends User {
    private static final long serialVersionUID = 1L;
    private final int tokenVersion;

    public AccountUserDetails(Account account, Collection<? extends GrantedAuthority> authorities) {
        super(account.getUsername(), account.getPassword(), authorities);
        this.tokenVersion = account.getTokenVersion();
    }
}
