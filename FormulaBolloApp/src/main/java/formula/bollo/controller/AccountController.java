package formula.bollo.controller;

import java.security.Principal;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import formula.bollo.model.AccountDTO;
import formula.bollo.config.JwtRequestFilter;
import formula.bollo.config.JwtConfig;
import formula.bollo.service.AccountService;
import formula.bollo.utils.Constants;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RestController
@RequestMapping(path = { Constants.ENDPOINT_ACCOUNT })
@Tag(name = Constants.TAG_ACCOUNT, description = Constants.TAG_ACCOUNT_SUMMARY)
public class AccountController {

    private AccountService accountService;

    public AccountController(
            AccountService accountService) {
        this.accountService = accountService;
    }

    @Operation(summary = "Login account", tags = Constants.TAG_ACCOUNT)
    @PostMapping(path = "/login", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> login(@RequestBody AccountDTO accountDTO, HttpServletRequest request) {
        log.info("Solicitud de login");
        return this.accountService.login(accountDTO, request.getRemoteAddr(), request.getHeader(JwtConfig.DEVICE_TOKEN_HEADER));
    }

    @Operation(summary = "Register account", tags = Constants.TAG_ACCOUNT)
    @PostMapping(path = "/register", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> register(@RequestBody AccountDTO accountDTO, HttpServletRequest request) {
        log.info("Solicitud de registro");
        return this.accountService.register(accountDTO, request.getRemoteAddr());
    }

    @Operation(summary = "Change Password", tags = Constants.TAG_ACCOUNT)
    @PostMapping(path = "/changePassword", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> changePassword(@RequestBody PasswordChangeRequest request,
            Principal principal, HttpServletRequest httpRequest) {
        log.info("Solicitud de cambio de contraseña");
        return this.accountService.changePassword(principal, request.password(), request.currentPassword(),
                (String) httpRequest.getAttribute(JwtRequestFilter.TOKEN_PURPOSE), httpRequest.getRemoteAddr(),
                httpRequest.getHeader(JwtConfig.DEVICE_TOKEN_HEADER));
    }

    public record PasswordChangeRequest(String password, String currentPassword) {
        @Override
        public String toString() {
            return "PasswordChangeRequest[password=***, currentPassword=***]";
        }
    }

    @Operation(summary = "Recover Password", tags = Constants.TAG_ACCOUNT)
    @PostMapping(path = "/recoverPassword", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> recoverPassword(@RequestBody RecoveryRequest body, HttpServletRequest request) {
        log.info("Solicitud de recuperacion de contraseña");
        return this.accountService.recoverPassword(body.email(), request.getRemoteAddr());
    }

    public record RecoveryRequest(String email) {
        @Override public String toString() { return "RecoveryRequest[email=***]"; }
    }

    @PostMapping(path = "/logout", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> logout(Principal principal, HttpServletRequest request) {
        return accountService.logout(principal, (String) request.getAttribute(JwtRequestFilter.TOKEN_PURPOSE));
    }

    @PostMapping(path = "/confirmEmail", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> confirmEmail(@RequestBody ConfirmationRequest body) {
        return accountService.confirmEmail(body.token());
    }

    public record ConfirmationRequest(String token) {
        @Override public String toString() { return "ConfirmationRequest[token=***]"; }
    }

    @PostMapping(path = "/exchangeRecovery", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> exchangeRecovery(@RequestBody ExchangeRequest body) {
        return accountService.exchangeRecoveryToken(body.token());
    }

    public record ExchangeRequest(String token) {
        @Override public String toString() { return "ExchangeRequest[token=***]"; }
    }

    @PostMapping(path = "/resendConfirmation", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> resendConfirmation(Principal principal, HttpServletRequest request) {
        return accountService.resendConfirmation(principal,
                (String) request.getAttribute(JwtRequestFilter.TOKEN_PURPOSE), request.getRemoteAddr());
    }

    @GetMapping(path = "/me", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<AccountService.AccountStatus> me(Principal principal) {
        return accountService.me(principal);
    }

    @DeleteMapping(path = "/me", produces = MediaType.TEXT_PLAIN_VALUE, consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> deleteMe(@RequestBody DeletionRequest body, Principal principal, HttpServletRequest request) {
        return accountService.deleteMe(principal, body.currentPassword(),
                (String) request.getAttribute(JwtRequestFilter.TOKEN_PURPOSE), request.getRemoteAddr(),
                request.getHeader(JwtConfig.DEVICE_TOKEN_HEADER));
    }

    public record DeletionRequest(String currentPassword) {
        @Override public String toString() { return "DeletionRequest[currentPassword=***]"; }
    }
}
