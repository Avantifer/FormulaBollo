package formula.bollo.service;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.security.Principal;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import io.jsonwebtoken.JwtException;
import jakarta.persistence.EntityManager;

import formula.bollo.config.JwtConfig;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.model.AccountUserDetails;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.utils.Constants;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Service
public class AccountService {
    private final PasswordEncoder passwordEncoder;
    private final String dummyPasswordHash;
    private static final String REGISTRATION_CONFLICT = "El usuario o el correo no están disponibles";
    private static final Pattern USERNAME = Pattern.compile("^[\\p{L}\\p{N}_ .-]{3,25}$");
    private static final Pattern INVISIBLE_LETTERS = Pattern.compile("[\u115F\u1160\u3164\uFFA0]");
    private static final Pattern EMAIL = Pattern.compile("^[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+(?:\\.[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+)*+@[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]*[a-zA-Z0-9])?)*+$");
    private static final Pattern LOG_WORD = Pattern.compile("\\S++");
    private AccountAttemptLimiter attemptLimiter = AccountAttemptLimiter.withDefaults(System::nanoTime);

    @Autowired
    void configureAttemptLimits(@Value("${account.rate-limit.window:" + AccountAttemptLimiter.DEFAULT_WINDOW + "}") String window,
            @Value("${account.rate-limit.login-account:" + AccountAttemptLimiter.DEFAULT_LOGIN_ACCOUNT + "}") int loginAccount,
            @Value("${account.rate-limit.login-ip:" + AccountAttemptLimiter.DEFAULT_LOGIN_IP + "}") int loginIp,
            @Value("${account.rate-limit.recovery-email:" + AccountAttemptLimiter.DEFAULT_RECOVERY_EMAIL + "}") int recoveryEmail,
            @Value("${account.rate-limit.recovery-ip:" + AccountAttemptLimiter.DEFAULT_RECOVERY_IP + "}") int recoveryIp,
            @Value("${account.rate-limit.recovery-email-total:" + AccountAttemptLimiter.DEFAULT_RECOVERY_EMAIL_TOTAL + "}") int recoveryEmailTotal,
            @Value("${account.rate-limit.login-account-total:" + AccountAttemptLimiter.DEFAULT_LOGIN_ACCOUNT_TOTAL + "}") int loginAccountTotal,
            @Value("${account.rate-limit.register-ip:" + AccountAttemptLimiter.DEFAULT_REGISTER_IP + "}") int registerIp) {
        attemptLimiter = new AccountAttemptLimiter(Duration.parse(window), loginAccount, loginIp, recoveryEmail, recoveryIp,
                recoveryEmailTotal, loginAccountTotal, registerIp, System::nanoTime);
    }

    private AccountRepository accountRepository;

    @Autowired
    private EntityManager entityManager;

    private AccountMapper accountMapper;

    private JwtConfig jwtConfig;

    private EmailService emailService;

    private final Executor recoveryMailExecutor;
    private final Clock clock;
    private final FantasyElectionRepository fantasyElectionRepository;
    private final CacheNotifier cacheNotifier;

    // Dónde vive el frontend que recibe el enlace del correo; en desarrollo: frontend.url=http://localhost:4200/
    @Value("${frontend.url:" + Constants.PRODUCTION_FRONTEND + "}")
    private String frontendUrl = Constants.PRODUCTION_FRONTEND;

    public AccountService(AccountRepository accountRepository, AccountMapper accountMapper, JwtConfig jwtConfig,
            EmailService emailService, @Qualifier("recoveryMailExecutor") Executor recoveryMailExecutor,
            PasswordEncoder passwordEncoder, Clock clock, FantasyElectionRepository fantasyElectionRepository,
            CacheNotifier cacheNotifier) {
        this.accountRepository = accountRepository;
        this.accountMapper = accountMapper;
        this.jwtConfig = jwtConfig;
        this.emailService = emailService;
        this.recoveryMailExecutor = recoveryMailExecutor;
        this.passwordEncoder = passwordEncoder;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
        this.clock = clock;
        this.fantasyElectionRepository = fantasyElectionRepository;
        this.cacheNotifier = cacheNotifier;
    }

    /**
     * Handles the login process for an account.
     *
     * @param accountDTO the AccountDTO containing the login credentials (username
     *                   and password)
     * @return ResponseEntity containing the JWT token if authentication is
     *         successful.
     */
    public ResponseEntity<String> login(AccountDTO accountDTO, String remoteAddress, String deviceToken) {
        String username = accountDTO == null ? null : accountDTO.getUsername();
        List<Account> accounts = username == null ? List.of() : accountRepository.findByUsername(username);
        String accountKey = accounts.isEmpty() ? username : accounts.getFirst().getUsername();
        ResponseEntity<String> response = attemptLimiter.login(accountKey, remoteAddress, deviceToken,
                () -> !accounts.isEmpty() && validDevice(deviceToken, accounts.getFirst()),
                () -> authenticate(accountDTO, accounts));
        if (response.getStatusCode().value() == 401 || response.getStatusCode().value() == 429) {
            String maskedUsername = username == null ? "***" : username.substring(0, Math.min(2, username.length())) + "***";
            log.warn("Login rechazado: estado={}, IP={}, usuario={}", response.getStatusCode().value(),
                    singleLine(remoteAddress), singleLine(maskedUsername));
        }
        return response;
    }

    private static String singleLine(String value) {
        return value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", " ");
    }

    private boolean validDevice(String token, Account account) {
        return account.getDeletedAt() == null
                && jwtConfig.isValidDeviceToken(token, accountMapper.accountToAccountDTO(account));
    }

    private ResponseEntity<String> withDeviceToken(String body, AccountDTO account) {
        String deviceToken = jwtConfig.generateDeviceToken(account);
        var response = ResponseEntity.ok();
        if (deviceToken != null) response.header(JwtConfig.DEVICE_TOKEN_HEADER, deviceToken);
        return response.body(body);
    }

    private ResponseEntity<String> authenticate(AccountDTO accountDTO, List<Account> account) {
        String password = accountDTO == null ? null : accountDTO.getPassword();
        boolean activeAccount = !account.isEmpty() && account.getFirst().getDeletedAt() == null;
        // Verificar siempre, tambien para cuentas inexistentes o eliminadas, sin revelar su existencia por el tiempo.
        boolean matches = passwordEncoder.matches(password == null ? "" : password,
                activeAccount ? account.getFirst().getPassword() : dummyPasswordHash);
        boolean goodCredentials = accountDTO != null && accountDTO.getUsername() != null && validPassword(password)
                && activeAccount && matches;

        if (!goodCredentials) {
            return new ResponseEntity<>("Las credenciales no son válidas", HttpStatusCode.valueOf(401));
        }

        AccountDTO adminDTO = this.accountMapper.accountToAccountDTO(account.get(0));
        String token = jwtConfig.generateToken(adminDTO);

        return withDeviceToken(token, adminDTO);
    }

    /**
     * Handles the register process for an account.
     *
     * @param accountDTO the AccountDTO containing the register credentials
     *                   (username and password)
     * @param remoteAddress IP del cliente que solicita el registro
     * @return ResponseEntity containing the JWT token if authentication is
     *         successful.
     */
    public ResponseEntity<String> register(AccountDTO accountDTO, String remoteAddress) {
        if (accountDTO == null || !validNewPassword(accountDTO.getPassword()))
            return ResponseEntity.badRequest().body("La contraseña debe tener al menos 8 caracteres");
        String username = accountDTO.getUsername() == null ? ""
                : Normalizer.normalize(accountDTO.getUsername(), Normalizer.Form.NFC);
        if (!USERNAME.matcher(username).matches() || !username.equals(username.strip())
                || INVISIBLE_LETTERS.matcher(username).find()) {
            return ResponseEntity.badRequest().body("El usuario debe tener entre 3 y 25 caracteres: letras, números, espacios, puntos, guiones o guiones bajos");
        }
        if (!validEmail(accountDTO.getEmail())) {
            return ResponseEntity.badRequest().body("El usuario o el correo no son validos");
        }
        accountDTO.setUsername(username);
        ResponseEntity<String> limited = attemptLimiter.register(remoteAddress);
        if (limited != null) return limited;

        List<Account> account = accountRepository.findByUsername(accountDTO.getUsername());

        if (!account.isEmpty()) {
            log.warn("El nombre de usuario ya ha sido utilizado");
            return ResponseEntity.status(409).body(REGISTRATION_CONFLICT);
        }

        account = accountRepository.findByEmail(accountDTO.getEmail());

        if (!account.isEmpty()) {
            log.warn("El correo ya ha sido utilizado");
            return ResponseEntity.status(409).body(REGISTRATION_CONFLICT);
        }

        // El cliente no decide su id ni su rol: con un id ajeno sobrescribiría otra cuenta y con admin=1 se haría administrador.
        accountDTO.setId(null);
        accountDTO.setAdmin(0);

        Account savedAccount;
        try {
            Account pending = accountDTOToAccount(accountDTO);
            pending.setEmailConfirmed(false);
            savedAccount = accountRepository.save(pending);
        } catch (DataIntegrityViolationException exception) {
            return ResponseEntity.status(409).body(REGISTRATION_CONFLICT);
        }
        AccountDTO savedDTO = this.accountMapper.accountToAccountDTO(savedAccount);
        String token = jwtConfig.generateToken(savedDTO);
        scheduleEmail(savedDTO, true);

        return new ResponseEntity<>(token, HttpStatusCode.valueOf(200));
    }

    @Transactional
    public ResponseEntity<String> confirmEmail(String token) {
        try {
            String username = jwtConfig.extractUsername(token);
            List<Account> accounts = accountRepository.findByUsernameForUpdate(username);
            if (!accounts.isEmpty() && accounts.getFirst().getDeletedAt() == null) {
                Account account = accounts.getFirst();
                jwtConfig.extractConfirmationUsername(token, accountMapper.accountToAccountDTO(account));
                if (!account.isEmailConfirmed()) {
                    account.setEmailConfirmed(true);
                    accountRepository.save(account);
                }
                return ResponseEntity.ok("Correo confirmado");
            }
        } catch (JwtException | IllegalArgumentException exception) {
            // Respuesta común para cualquier enlace inválido, sin registrar su contenido.
        }
        return ResponseEntity.badRequest().body("El enlace no es válido o ha caducado");
    }

    @Transactional
    public ResponseEntity<String> exchangeRecoveryToken(String token) {
        try {
            String username = jwtConfig.extractUsername(token);
            if (username != null && !username.isBlank() && jwtConfig.extractExpiration(token) != null
                    && "recovery".equals(jwtConfig.extractClaim(token, claims -> claims.get("purpose", String.class)))
                    && !jwtConfig.extractAllClaims(token).containsKey("exchanged")) {
                List<Account> accounts = accountRepository.findByUsername(username);
                if (!accounts.isEmpty() && accounts.getFirst().getDeletedAt() == null) {
                    Account account = accounts.getFirst();
                    if (jwtConfig.validateToken(token, new AccountUserDetails(account, List.of()))) {
                        AccountDTO dto = accountMapper.accountToAccountDTO(account);
                        int version = account.getTokenVersion();
                        if (accountRepository.incrementTokenVersionIfCurrent(username, version) == 1) {
                            dto.setTokenVersion(version + 1);
                            return ResponseEntity.ok(jwtConfig.generateRecoveryToken(dto, JwtConfig.RECOVERY_EXCHANGE_TOKEN_VALIDITY));
                        }
                    }
                }
            }
        } catch (JwtException | IllegalArgumentException exception) {
            // Respuesta común para cualquier enlace inválido, sin registrar su contenido.
        }
        return ResponseEntity.badRequest().body("El enlace no es válido o ha caducado");
    }

    public ResponseEntity<AccountStatus> me(Principal principal) {
        List<Account> accounts = principal == null ? List.of() : accountRepository.findByUsername(principal.getName());
        if (accounts.isEmpty() || accounts.getFirst().getDeletedAt() != null) {
            return ResponseEntity.status(403).build();
        }
        Account account = accounts.getFirst();
        return ResponseEntity.ok(new AccountStatus(account.getUsername(), account.isEmailConfirmed()));
    }

    public record AccountStatus(String username, boolean emailConfirmed) {}

    public ResponseEntity<String> logout(Principal principal, String purpose) {
        if (principal == null || !"session".equals(purpose)) return ResponseEntity.status(403).build();
        if (accountRepository.incrementTokenVersion(principal.getName()) != 1) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok("Has cerrado sesión correctamente");
    }

    @Transactional
    public ResponseEntity<String> deleteMe(Principal principal, String currentPassword, String purpose, String remoteAddress,
            String deviceToken) {
        if (principal == null || !"session".equals(purpose)) return ResponseEntity.status(403).build();
        if (currentPassword == null || currentPassword.isBlank()) {
            return ResponseEntity.badRequest().body("La contraseña actual es obligatoria");
        }
        String username = principal.getName();
        List<Account> accounts = accountRepository.findByUsername(username);
        if (accounts.isEmpty()) return ResponseEntity.status(403).build();
        Account account = accounts.getFirst();
        if (account.getDeletedAt() != null) return ResponseEntity.ok("Cuenta eliminada");
        ResponseEntity<String> checked = checkCurrentPassword(currentPassword, account, remoteAddress, deviceToken);
        if (!checked.getStatusCode().is2xxSuccessful()) return checked;
        String encodedPassword = passwordEncoder.encode(UUID.randomUUID().toString());
        Account verified = account;
        // La consulta con bloqueo debe releer la fila, no reutilizar la entidad verificada.
        entityManager.detach(verified);
        accounts = accountRepository.findByUsernameForUpdate(username);
        if (accounts.isEmpty()) return ResponseEntity.status(403).build();
        account = accounts.getFirst();
        if (credentialsChanged(verified, account)) {
            return ResponseEntity.status(409).body("La cuenta ha cambiado. Vuelve a intentarlo");
        }
        if (account.getAdmin() == 1) {
            return ResponseEntity.status(403).body("Las cuentas de administrador no se pueden eliminar desde aquí");
        }
        boolean hasElections = fantasyElectionRepository.existsByAccountId(account.getId());
        account.setUsername("~" + account.getId());
        account.setEmail("~" + account.getId() + "@deleted_account.invalid");
        account.setPassword(encodedPassword);
        account.setAdmin(0);
        account.setEmailConfirmed(false);
        account.setDeletedAt(LocalDateTime.now(clock));
        accountRepository.save(account);
        if (hasElections) cacheNotifier.publish();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            Long accountId = account.getId();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    log.info("Cuenta eliminada: id={}", accountId);
                }
            });
        }
        return ResponseEntity.ok("Cuenta eliminada");
    }

    public ResponseEntity<String> resendConfirmation(Principal principal, String purpose, String remoteAddress) {
        if (principal == null || !"session".equals(purpose)) return ResponseEntity.status(403).build();
        List<Account> accounts = accountRepository.findByUsername(principal.getName());
        if (accounts.isEmpty() || accounts.getFirst().getDeletedAt() != null) return ResponseEntity.status(403).build();
        Account account = accounts.getFirst();
        if (account.isEmailConfirmed()) return ResponseEntity.ok("Tu correo ya está confirmado");
        ResponseEntity<String> limited = attemptLimiter.recovery(account.getEmail(), remoteAddress);
        if (limited != null) return limited;
        if (accountRepository.claimConfirmationResend(account.getId()) != 1) {
            return ResponseEntity.status(429).body("Has alcanzado el límite de reenvíos de confirmación");
        }
        if (!scheduleEmail(accountMapper.accountToAccountDTO(account), true)) {
            accountRepository.releaseConfirmationResend(account.getId());
            return ResponseEntity.status(503).body("No se ha podido programar el correo. Inténtalo más tarde");
        }
        return ResponseEntity.ok("Se enviará el correo de confirmación");
    }

    /**
     * Changes the password of an existing account.
     *
     * @param principal usuario autenticado cuya contraseña se cambia
     * @param password the new password to be encrypted and set for the account
     * @param currentPassword contraseña actual, obligatoria salvo para recuperación
     * @param purpose propósito del token validado por el filtro JWT
     * @param remoteAddress IP del cliente para limitar los intentos de contraseña actual
     * @return ResponseEntity<String> a response entity with a success messageor
     *         failed.
     */
    @Transactional
    public ResponseEntity<String> changePassword(Principal principal, String password, String currentPassword,
            String purpose, String remoteAddress, String deviceToken) {
        if (!validNewPassword(password)) {
            return ResponseEntity.badRequest().body("La contraseña debe tener al menos 8 caracteres");
        }
        boolean recovery = "recovery".equals(purpose);
        if (!recovery && (currentPassword == null || currentPassword.isBlank())) {
            return ResponseEntity.badRequest().body("La contraseña actual es obligatoria");
        }
        String username = principal.getName();
        List<Account> account = accountRepository.findByUsername(username);

        if (account.isEmpty()) {
            log.warn("No se ha podido encontrar el usuario");
            return ResponseEntity.status(403).build();
        }
        if (account.getFirst().getDeletedAt() != null) return ResponseEntity.status(403).build();

        if (!recovery) {
            ResponseEntity<String> checked = checkCurrentPassword(currentPassword, account.get(0), remoteAddress, deviceToken);
            if (!checked.getStatusCode().is2xxSuccessful()) return checked;
        }

        String encodedPassword = passwordEncoder.encode(password);
        Account verified = account.getFirst();
        entityManager.detach(verified);
        account = accountRepository.findByUsernameForUpdate(username);
        if (account.isEmpty()) return ResponseEntity.status(403).build();
        if (credentialsChanged(verified, account.getFirst())) {
            return ResponseEntity.status(409).body("La cuenta ha cambiado. Vuelve a intentarlo");
        }
        account.get(0).setPassword(encodedPassword);
        accountRepository.save(account.get(0));

        return withDeviceToken("Se ha cambiado la contraseña correctamente", accountMapper.accountToAccountDTO(account.get(0)));
    }

    /**
     * Recovers the password by sending an email with a recovery link to the user.
     *
     * @param email The email address associated with the account for password
     *              recovery.
     * @return ResponseEntity<String> with the status of the operation.
     */
    public ResponseEntity<String> recoverPassword(String email, String remoteAddress) {
        // Conservar la normalización de espacios y mayúsculas, pero validar antes de consultar.
        email = email == null ? null : email.strip();
        if (!validEmail(email)) return ResponseEntity.badRequest().body("El usuario o el correo no son validos");
        email = AccountAttemptLimiter.normalize(email);
        List<Account> account = accountRepository.findByEmail(email);
        String accountKey = account.isEmpty() ? email : account.getFirst().getEmail();
        ResponseEntity<String> limited = attemptLimiter.recovery(accountKey, remoteAddress);
        if (limited != null) {
            log.warn("Recuperacion bloqueada: IP={}", singleLine(remoteAddress));
            return limited;
        }
        if (account.isEmpty() || account.getFirst().getDeletedAt() != null) {
            log.info("Solicitud de recuperacion de contraseña procesada");
        } else {
            AccountDTO accountDTO = this.accountMapper.accountToAccountDTO(account.get(0));
            scheduleEmail(accountDTO, false);
        }

        // Misma respuesta exista o no la cuenta, para no revelar qué correos están registrados.
        return new ResponseEntity<>("Si el correo está registrado, recibirás un mensaje con el enlace para recuperar la contraseña",
                HttpStatusCode.valueOf(200));
    }

    private Account accountDTOToAccount(AccountDTO accountDTO) {
        Account account = this.accountMapper.accountDTOToAccount(accountDTO);
        if (account.getId() != null && account.getId() == 0) {
            account.setId(null);
        }
        if (accountDTO.getPassword() != null) {
            account.setPassword(this.passwordEncoder.encode(accountDTO.getPassword()));
        }
        return account;
    }

    private boolean validPassword(String password) {
        return password != null && !password.isEmpty();
    }

    private boolean validEmail(String email) {
        return email != null && email.length() <= 100 && EMAIL.matcher(email).matches();
    }

    private boolean credentialsChanged(Account verified, Account locked) {
        return locked.getDeletedAt() != null || !Objects.equals(locked.getPassword(), verified.getPassword())
                || locked.getTokenVersion() != verified.getTokenVersion();
    }

    private ResponseEntity<String> checkCurrentPassword(String password, Account account, String remoteAddress,
            String deviceToken) {
        ResponseEntity<String> checked = attemptLimiter.login(account.getUsername(), remoteAddress, deviceToken,
                () -> validDevice(deviceToken, account),
                () -> passwordEncoder.matches(password, account.getPassword())
                        ? ResponseEntity.ok("")
                        : ResponseEntity.status(401).body("La contraseña actual no es válida"));
        return checked.getStatusCode().value() == 401 ? ResponseEntity.badRequest().body(checked.getBody()) : checked;
    }

    private boolean validNewPassword(String password) {
        return validPassword(password) && !password.isBlank() && password.length() >= 8;
    }

    private boolean scheduleEmail(AccountDTO accountDTO, boolean confirmation) {
        try {
            recoveryMailExecutor.execute(() -> sendEmail(accountDTO, confirmation));
            return true;
        } catch (RejectedExecutionException exception) {
            log.warn("Cola de {} llena; no se ha programado el correo: cuenta={}",
                    confirmation ? "confirmacion" : "recuperacion", accountDTO.getId());
            return false;
        }
    }

    private void sendEmail(AccountDTO accountDTO, boolean confirmation) {
        String base = this.frontendUrl.endsWith("/") ? this.frontendUrl : this.frontendUrl + "/";
        String token = null;
        String link = null;
        Exception failure;
        try {
            token = confirmation ? this.jwtConfig.generateConfirmationToken(accountDTO)
                    : this.jwtConfig.generateRecoveryToken(accountDTO);
            link = base + (confirmation ? "fantasy/confirmEmail/" : "fantasy/recoverPassword/") + token;
            String message = (confirmation ? "Para confirmar tu correo, haz click en el siguiente enlace:\n%s\n"
                    : "Para recuperar la contraseña, haz click en el siguiente enlace:\n%s\n").formatted(link);
            failure = this.emailService.sendSimpleMessage(accountDTO.getEmail(),
                    confirmation ? "Confirma tu correo" : "Contraseña olvidada", message);
        } catch (RuntimeException exception) {
            failure = exception;
        }
        if (failure != null) {
            Throwable root = org.springframework.core.NestedExceptionUtils.getMostSpecificCause(failure);
            String detail = String.valueOf(root.getMessage());
            for (String secret : new String[] {link, token, base, accountDTO.getEmail()}) {
                if (secret != null && !secret.isEmpty()) {
                    detail = detail.replace(secret, "[redacted]");
                }
            }
            // Los errores SMTP pueden incluir otros correos o URLs. Redactar la palabra completa con un recorrido lineal.
            detail = LOG_WORD.matcher(detail).replaceAll(match -> {
                String word = match.group();
                String lower = word.toLowerCase(Locale.ROOT);
                return Matcher.quoteReplacement(word.contains("@") || lower.contains("http://") || lower.contains("https://")
                        ? "[redacted]" : word);
            });
            log.error("Error al enviar {}: cuenta={}, causa={}: {}", confirmation ? "confirmacion" : "recuperacion", accountDTO.getId(),
                    root.getClass().getSimpleName(), singleLine(detail));
        }
    }
}
