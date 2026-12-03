package formula.bollo.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.config.JwtConfig;
import formula.bollo.config.RecoveryMailConfig;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.model.AccountDTO;
import formula.bollo.repository.AccountRepository;
import formula.bollo.service.AccountService;
import formula.bollo.service.EmailService;

@ExtendWith(MockitoExtension.class)
@Isolated
class AccountRecoveryHttpTest {
    private static final String RESPONSE = "Si el correo está registrado, recibirás un mensaje con el enlace para recuperar la contraseña";
    private static final String EMAIL = "private@example.com";
    @Mock AccountRepository repository;
    @Mock AccountMapper mapper;
    @Mock JwtConfig jwt;
    @Mock EmailService emailService;
    ThreadPoolTaskExecutor recoveryMailExecutor;
    AnnotationConfigApplicationContext context;
    AccountService service;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        context = new AnnotationConfigApplicationContext(RecoveryMailConfig.class);
        recoveryMailExecutor = context.getBean("recoveryMailExecutor", ThreadPoolTaskExecutor.class);
        service = new AccountService(repository, mapper, jwt, emailService, recoveryMailExecutor, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        mvc = MockMvcBuilders.standaloneSetup(new AccountController(service)).build();
    }

    @AfterEach
    void shutdown() {
        context.close();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void requestReturnsWhileTokenGenerationOrMailDeliveryIsBlocked(boolean blockToken) throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var completed = new CountDownLatch(1);
        Account account = new Account(1L, "ana", "hash", 0, EMAIL, true, null, 0, 0);
        AccountDTO dto = new AccountDTO(1L, "ana", "hash", 0, EMAIL, 0);
        when(repository.findByEmail(EMAIL)).thenReturn(List.of(account));
        when(mapper.accountToAccountDTO(account)).thenReturn(dto);
        if (blockToken) {
            when(jwt.generateRecoveryToken(dto)).thenAnswer(invocation -> {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS), "No se liberó la generación del token");
                return "token";
            });
        }
        when(emailService.sendSimpleMessage(eq(EMAIL), anyString(), anyString())).thenAnswer(invocation -> {
            if (!blockToken) {
                entered.countDown();
                assertTrue(release.await(10, TimeUnit.SECONDS), "No se liberó el envío");
            }
            completed.countDown();
            return null;
        });

        try (var requests = Executors.newSingleThreadExecutor()) {
            var response = requests.submit(() -> mvc.perform(post("/account/recoverPassword")
                    .contentType("application/json").content("{\"email\":\"" + EMAIL + "\"}"))
                    .andExpect(status().isOk()).andExpect(content().string(RESPONSE)).andReturn());
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS), "No comenzó la tarea de recuperación");
                assertDoesNotThrow(() -> response.get(2, TimeUnit.SECONDS), "La petición espera a la tarea bloqueada");
                assertEquals(1, release.getCount(), "La petición debe terminar antes de liberar la tarea");
                assertEquals(1, completed.getCount(), "El envío todavía debe estar pendiente");
            } finally {
                release.countDown();
                response.get(2, TimeUnit.SECONDS);
                assertTrue(completed.await(2, TimeUnit.SECONDS));
            }
        }
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void fullQueueStillReturnsTheSameResponseWithoutLoggingTheEmail(CapturedOutput output) throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        Account account = new Account(1L, "ana", "hash", 0, EMAIL, true, null, 0, 0);
        when(repository.findByEmail(EMAIL)).thenReturn(List.of(account));
        when(mapper.accountToAccountDTO(account)).thenReturn(new AccountDTO(1L, "ana", "hash", 0, EMAIL, 0));
        try {
            for (int i = 0; i < 2; i++) {
                recoveryMailExecutor.execute(() -> {
                    entered.countDown();
                    try {
                        assertTrue(release.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(exception);
                    }
                });
            }
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            // Ocupamos las 32 plazas de la cola con los dos hilos bloqueados.
            for (int i = 0; i < 32; i++) recoveryMailExecutor.execute(() -> {});
            mvc.perform(post("/account/recoverPassword").contentType("application/json")
                    .content("{\"email\":\"" + EMAIL + "\"}"))
                    .andExpect(status().isOk()).andExpect(content().string(RESPONSE));

            assertTrue(output.getAll().contains("Cola de recuperacion llena"), output.getAll());
            assertFalse(output.getAll().contains(EMAIL), output.getAll());
            verifyNoInteractions(jwt, emailService);
        } finally {
            release.countDown();
        }
    }
}
