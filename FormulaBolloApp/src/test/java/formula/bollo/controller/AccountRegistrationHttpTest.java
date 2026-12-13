package formula.bollo.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.List;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Scope;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.config.JwtConfig;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.AccountRepository;
import formula.bollo.service.AccountService;
import formula.bollo.service.EmailService;

@Execution(ExecutionMode.SAME_THREAD)
@SpringJUnitConfig(AccountRegistrationHttpTest.Config.class)
@TestPropertySource(properties = {"account.rate-limit.register-ip=2", "account.rate-limit.window=PT30S"})
class AccountRegistrationHttpTest {
    private static final String USERNAME_MESSAGE = "El usuario debe tener entre 3 y 25 caracteres: letras, números, espacios, puntos, guiones o guiones bajos";
    @Autowired AccountService service;
    @Autowired AccountRepository repository;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        reset(repository);
        when(repository.save(any(Account.class))).thenAnswer(i -> i.getArgument(0));
        mvc = MockMvcBuilders.standaloneSetup(new AccountController(service)).build();
    }

    MockHttpServletRequestBuilder registration(String username, String password, String email) {
        // Todos los valores de la tabla son literales sin comillas ni controles JSON.
        String name = username == null ? "null" : "\"" + username + "\"";
        return post("/account/register").characterEncoding("UTF-8").contentType("application/json")
                .content("{\"username\":" + name + ",\"password\":\"" + password + "\",\"email\":\"" + email + "\",\"admin\":0}");
    }

    @ParameterizedTest
    @CsvSource({"true,false,false", "false,true,false", "true,true,false", "false,false,true"})
    void registrationConflictsHaveTheSameBody(boolean usernameTaken, boolean emailTaken, boolean duplicateOnSave) throws Exception {
        if (usernameTaken) when(repository.findByUsername("ana")).thenReturn(List.of(new Account()));
        if (emailTaken) when(repository.findByEmail("ana@example.com")).thenReturn(List.of(new Account()));
        if (duplicateOnSave) when(repository.save(any(Account.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate"));

        mvc.perform(registration("ana", "password", "ana@example.com"))
                .andExpect(status().isConflict())
                .andExpect(content().string("El usuario o el correo no están disponibles"));
    }

    @Test
    void configuredRegisterIpLimitCountsSuccessAndConflictAndLeavesOtherIpsAlone() throws Exception {
        mvc.perform(registration("new", "password", "new@example.com")).andExpect(status().isOk());
        when(repository.findByUsername("ana")).thenReturn(List.of(new Account()));
        mvc.perform(registration("ana", "password", "ana@example.com")).andExpect(status().isConflict());
        mvc.perform(registration("third", "password", "third@example.com"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "30"))
                .andExpect(content().string("Demasiados intentos. Intentalo mas tarde"));
        mvc.perform(registration("third", "password", "third@example.com")
                .with(request -> { request.setRemoteAddr("192.0.2.2"); return request; }))
                .andExpect(status().isOk());
        verify(repository, times(1)).findByUsername("third");
        verify(repository, times(2)).save(any(Account.class));
    }

    @Test
    void emailConflictsAlsoConsumeValidatedRegistrationSlots() throws Exception {
        when(repository.findByEmail("used@example.com")).thenReturn(List.of(new Account()));
        mvc.perform(registration("first", "password", "used@example.com")).andExpect(status().isConflict());
        mvc.perform(registration("second", "password", "used@example.com")).andExpect(status().isConflict());
        mvc.perform(registration("third", "password", "used@example.com"))
                .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "30"));
        verify(repository, times(2)).findByEmail("used@example.com");
        verify(repository, never()).save(any());
    }

    @Test
    void invalidInputAndMalformedJsonDoNotConsumeRegistrationSlots() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(registration("valid", "short", "valid@example.com")).andExpect(status().isBadRequest());
            mvc.perform(registration("valid", "password", "invalid")).andExpect(status().isBadRequest());
            mvc.perform(post("/account/register").contentType("application/json").content("{"))
                    .andExpect(status().isBadRequest());
        }
        verifyNoInteractions(repository);
        when(repository.findByUsername("valid")).thenReturn(List.of(new Account()));
        mvc.perform(registration("valid", "password", "valid@example.com")).andExpect(status().isConflict());
        mvc.perform(registration("valid", "password", "valid@example.com")).andExpect(status().isConflict());
        mvc.perform(registration("valid", "password", "valid@example.com")).andExpect(status().isTooManyRequests());
    }

    @Test
    void invalidUsernamesDoNotConsumeRegistrationSlots() throws Exception {
        for (int i = 0; i < 3; i++) {
            mvc.perform(registration("bad/name", "password", "valid@example.com")).andExpect(status().isBadRequest());
        }
        mvc.perform(registration("valid", "password", "valid@example.com")).andExpect(status().isOk());
        mvc.perform(registration("valid2", "password", "valid2@example.com")).andExpect(status().isOk());
        mvc.perform(registration("valid3", "password", "valid3@example.com")).andExpect(status().isTooManyRequests());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "ab", "abcdefghijklmnopqrstuvwxyz", " ana", "ana ", "bad/name", "bad@name", "bad😀", "a\u200Bb", "a\u115Fb", "a\u1160b", "a\u3164b", "a\uFFA0b"})
    void invalidUsernamesReturnTheSpecificMessageBeforePersistence(String username) throws Exception {
        mvc.perform(registration(username, "password", "ana@example.com"))
                .andExpect(status().isBadRequest()).andExpect(content().string(USERNAME_MESSAGE));
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ana María", "abc", "a.b-c_d 9", "abcdefghijklmnopqrstuvwxy", "José", "李小龙"})
    void validUsernamesKeepInnerSpacesAccentsAndAllowedPunctuation(String username) throws Exception {
        mvc.perform(registration(username, "password", "ana@example.com")).andExpect(status().isOk());
        var saved = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(saved.capture());
        assertEquals(username, saved.getValue().getUsername());
    }

    @Test
    void usernameIsNormalizedToNfcBeforeLookupAndPersistence() throws Exception {
        mvc.perform(registration("Jose\u0301 Mari\u0301a", "password", "ana@example.com")).andExpect(status().isOk());
        verify(repository).findByUsername("José María");
        var saved = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(saved.capture());
        assertEquals("José María", saved.getValue().getUsername());
    }

    @Test
    void usernameLengthIsCheckedAfterNfcNormalization() throws Exception {
        mvc.perform(registration("e\u0301".repeat(25), "password", "ana@example.com")).andExpect(status().isOk());
        var saved = ArgumentCaptor.forClass(Account.class);
        verify(repository).save(saved.capture());
        assertEquals("é".repeat(25), saved.getValue().getUsername());
    }

    @Test
    void invalidEmailKeepsItsExistingMessage() throws Exception {
        mvc.perform(registration("ana", "password", "invalid"))
                .andExpect(status().isBadRequest()).andExpect(content().string("El usuario o el correo no son validos"));
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"a", "old/name", " ana ", "a\u115Fb"})
    void loginDoesNotApplyTheRegistrationUsernameRule(String username) throws Exception {
        mvc.perform(post("/account/login").characterEncoding("UTF-8").contentType("application/json")
                .content("{\"username\":\"" + username + "\",\"password\":\"bad\",\"admin\":0}"))
                .andExpect(status().isUnauthorized());
        verify(repository).findByUsername(username);
    }

    @TestConfiguration
    static class Config {
        @Bean AccountRepository repository() { return mock(AccountRepository.class); }
        @Bean EntityManager entityManager() { return mock(EntityManager.class); }
        @Bean AccountMapper mapper() { return Mappers.getMapper(AccountMapper.class); }
        @Bean JwtConfig jwt() { return mock(JwtConfig.class); }
        @Bean EmailService email() { return mock(EmailService.class); }
        // Una instancia por test, configurada por Spring; no se llama a nuevas firmas ni se comparte el contador.
        @Bean @Scope("prototype")
        AccountService service(AccountRepository repository, AccountMapper mapper, JwtConfig jwt, EmailService email) {
            return new AccountService(repository, mapper, jwt, email, Runnable::run, formula.bollo.config.SecurityConfigurer.passwordEncoder(),
                java.time.Clock.systemUTC(), org.mockito.Mockito.mock(formula.bollo.repository.FantasyElectionRepository.class),
                org.mockito.Mockito.mock(formula.bollo.service.CacheNotifier.class));
        }
    }
}
