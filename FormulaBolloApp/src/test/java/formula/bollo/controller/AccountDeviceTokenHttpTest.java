package formula.bollo.controller;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.List;
import java.util.function.LongSupplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.config.JwtConfig;
import formula.bollo.config.SecurityConfigurer;
import formula.bollo.entity.Account;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.AccountRepository;
import formula.bollo.repository.FantasyElectionRepository;
import formula.bollo.service.AccountService;
import formula.bollo.service.CacheNotifier;
import formula.bollo.service.EmailService;

class AccountDeviceTokenHttpTest {
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        AccountRepository repository = mock(AccountRepository.class);
        PasswordEncoder encoder = SecurityConfigurer.passwordEncoder();
        Account account = new Account(1L, "ana", encoder.encode("correct-password"), 0,
                "ana@example.com", true, null, 0, 0);
        when(repository.findByUsername("ana")).thenReturn(List.of(account));

        JwtConfig jwtConfig = new JwtConfig();
        ReflectionTestUtils.setField(jwtConfig, "secret", "obviously-fake-test-secret-for-device-token-http-tests-only");
        AccountService service = new AccountService(repository, Mappers.getMapper(AccountMapper.class),
                jwtConfig, mock(EmailService.class), Runnable::run, encoder, Clock.systemUTC(),
                mock(FantasyElectionRepository.class), mock(CacheNotifier.class));

        // Keep the account-wide delay active throughout both final login requests.
        Object limiter = ReflectionTestUtils.getField(service, "attemptLimiter");
        ReflectionTestUtils.setField(limiter, "ticker", (LongSupplier) () -> 0L);
        mvc = MockMvcBuilders.standaloneSetup(new AccountController(service)).build();
    }

    @Test
    void deviceTokenAllowsLoginFromANewIpDuringAccountWideDelay() throws Exception {
        String deviceToken = mvc.perform(login("192.0.2.1", "correct-password"))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Device-Token"))
                .andReturn().getResponse().getHeader("X-Device-Token");

        for (int i = 1; i <= 50; i++) {
            mvc.perform(login("198.51.100." + i, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }

        mvc.perform(login("203.0.113.1", "correct-password"))
                .andExpect(status().isTooManyRequests());
        mvc.perform(login("203.0.113.2", "correct-password")
                .header("X-Device-Token", deviceToken))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder login(String ip, String password) {
        return post("/account/login").contentType("application/json")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .content("{\"username\":\"ana\",\"password\":\"%s\",\"admin\":0}".formatted(password));
    }
}
