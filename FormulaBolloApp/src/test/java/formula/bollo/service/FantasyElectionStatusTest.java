package formula.bollo.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

import formula.bollo.controller.FantasyController;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.mapper.FantasyPriceMapper;
import formula.bollo.mapper.FantasyPointsMapper;
import formula.bollo.mapper.FantasyElectionMapper;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.AccountMapper;
import formula.bollo.repository.*;

class FantasyElectionStatusTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(FantasyClasificationService.class, FantasyPriceService.class, FantasyElectionService.class)
            .withBean(AccountRepository.class, () -> mock(AccountRepository.class))
            .withBean(RaceRepository.class, () -> mock(RaceRepository.class))
            .withBean(RaceService.class, () -> mock(RaceService.class))
            .withBean(ResultRepository.class, () -> mock(ResultRepository.class))
            .withBean(FantasyElectionRepository.class, () -> mock(FantasyElectionRepository.class))
            .withBean(FantasyPriceDriverRepository.class, () -> mock(FantasyPriceDriverRepository.class))
            .withBean(FantasyPriceTeamRepository.class, () -> mock(FantasyPriceTeamRepository.class))
            .withBean(FantasyPointsDriverRepository.class, () -> mock(FantasyPointsDriverRepository.class))
            .withBean(FantasyPointsTeamRepository.class, () -> mock(FantasyPointsTeamRepository.class))
            .withBean(FantasyElectionMapper.class, () -> mock(FantasyElectionMapper.class))
            .withBean(FantasyPriceMapper.class, () -> mock(FantasyPriceMapper.class))
            .withBean(FantasyPointsMapper.class,
                    () -> mock(FantasyPointsMapper.class))
            .withBean(AccountMapper.class, () -> mock(AccountMapper.class))
            .withBean(DriverMapper.class, () -> mock(DriverMapper.class))
            .withBean(TeamMapper.class, () -> mock(TeamMapper.class))
            .withBean(Clock.class, Clock::systemUTC);

    @Test
    void disabledRejectsBeforeValidationWithoutRepositoryAccess() {
        context.withPropertyValues("fantasy.election.enabled=false").run(ctx -> {
            var error = assertThrows(ResponseStatusException.class,
                    () -> ctx.getBean(FantasyElectionService.class).saveFantasyElection(null, "ana"));
            assertEquals(403, error.getStatusCode().value());
            assertEquals("La elección de Fantasy no está habilitada.", error.getReason());
            verifyNoInteractions(ctx.getBean(AccountRepository.class), ctx.getBean(RaceRepository.class),
                    ctx.getBean(ResultRepository.class), ctx.getBean(FantasyElectionRepository.class),
                    ctx.getBean(FantasyPriceDriverRepository.class), ctx.getBean(FantasyPriceTeamRepository.class),
                    ctx.getBean(FantasyPointsDriverRepository.class), ctx.getBean(FantasyPointsTeamRepository.class));
        });
    }

    @Test
    void undefinedPropertyDisablesSaving() {
        context.run(ctx -> {
            var error = assertThrows(ResponseStatusException.class,
                    () -> ctx.getBean(FantasyElectionService.class).saveFantasyElection(null, "ana"));
            assertEquals(403, error.getStatusCode().value());
        });
    }

    @Test
    void applicationPropertyDefaultsToFalse() throws Exception {
        Properties properties = new Properties();
        try (var stream = getClass().getResourceAsStream("/application.properties")) {
            properties.load(stream);
        }
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new PropertiesPropertySource("application", properties));
        assertEquals("false", environment.getProperty("fantasy.election.enabled"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publicEndpointReflectsServiceConfiguration(boolean enabled) {
        context.withPropertyValues("fantasy.election.enabled=" + enabled).run(ctx -> {
            FantasyController controller = new FantasyController(ctx.getBean(FantasyClasificationService.class), ctx.getBean(FantasyPriceService.class),
                    ctx.getBean(FantasyElectionService.class), mock(formula.bollo.controller.StatisticsRequestValidator.class));
            MockMvcBuilders.standaloneSetup(controller).build().perform(get("/fantasy/electionStatus"))
                    .andExpect(status().isOk())
                    .andExpect(content().json("{\"enabled\":" + enabled + "}"));
        });
    }
}
