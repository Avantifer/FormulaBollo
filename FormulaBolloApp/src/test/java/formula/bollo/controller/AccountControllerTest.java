package formula.bollo.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import java.security.Principal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.AccountRepository;
import formula.bollo.service.AccountService;

@ExtendWith(MockitoExtension.class)
class AccountControllerTest {

    @InjectMocks
    private AccountController accountController;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AccountMapper accountMapper;

    @Mock
    private AccountService accountService;

    @Test
    void recoveryRequestRedactsEmail() {
        String text = new AccountController.RecoveryRequest("ana@example.com").toString();

        assertEquals("RecoveryRequest[email=***]", text);
        assertFalse(text.contains("ana@example.com"));
    }

    @Test
    void exchangeRecoveryReturnsTheTokenAsTextAndRedactsTheRequest() {
        var request = new AccountController.ExchangeRequest("original-token");
        when(accountService.exchangeRecoveryToken("original-token")).thenReturn(ResponseEntity.ok("exchanged-token"));

        var response = accountController.exchangeRecovery(request);

        assertEquals(200, response.getStatusCode().value());
        assertEquals("exchanged-token", response.getBody());
        assertEquals("ExchangeRequest[token=***]", request.toString());
    }

    @Test
    void changePasswordWithoutPasswordIsRejected() {
        AccountService service = new AccountService(accountRepository, accountMapper, null, null, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        AccountController controller = new AccountController(service);
        ResponseEntity<String> response = controller.changePassword(new AccountController.PasswordChangeRequest(null, null), () -> "ana",
                new MockHttpServletRequest());

        assertEquals(400, response.getStatusCode().value());
        assertEquals("La contraseña debe tener al menos 8 caracteres", response.getBody());
        verifyNoInteractions(accountRepository, accountMapper);
    }

    @Test
    void changePasswordWithBlankPasswordIsRejected() {
        AccountService service = new AccountService(accountRepository, accountMapper, null, null, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        AccountController controller = new AccountController(service);
        ResponseEntity<String> response = controller.changePassword(new AccountController.PasswordChangeRequest("        ", null), () -> "ana",
                new MockHttpServletRequest());

        assertEquals(400, response.getStatusCode().value());
        assertEquals("La contraseña debe tener al menos 8 caracteres", response.getBody());
        verifyNoInteractions(accountRepository, accountMapper);
    }

    @Test
    void changePasswordWithOwnTokenIsAllowed() {
        Principal principal = () -> "ana";
        var request = new MockHttpServletRequest();
        when(accountService.changePassword(principal, "nueva123", "actual123", null, request.getRemoteAddr(), null))
                .thenReturn(ResponseEntity.ok("ok"));

        ResponseEntity<String> response = accountController.changePassword(
                new AccountController.PasswordChangeRequest("nueva123", "actual123"), principal, request);

        assertEquals(200, response.getStatusCode().value());
        verify(accountService).changePassword(principal, "nueva123", "actual123", null, request.getRemoteAddr(), null);
    }
}
