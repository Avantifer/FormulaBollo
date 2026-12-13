package formula.bollo.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.mapper.ResultMapper;
import formula.bollo.repository.ResultRepository;
import formula.bollo.repository.DriverRepository;
import formula.bollo.repository.SeasonRepository;
import formula.bollo.service.RaceCloseService;
import formula.bollo.service.ResultService;
import formula.bollo.service.StatisticsService;

class PublicStatisticsValidationTest {
    final StatisticsService stats = mock(StatisticsService.class);
    final ResultService results = mock(ResultService.class);
    final DriverRepository drivers = mock(DriverRepository.class);
    final StatisticsRequestValidator validator = new StatisticsRequestValidator(
            mock(SeasonRepository.class), drivers);
    final StatisticsController statistics = new StatisticsController(stats, validator);
    final ResultController result = new ResultController(mock(ResultRepository.class), mock(ResultMapper.class), results,
            validator, mock(RaceCloseService.class), mock(formula.bollo.service.ResultsVersionService.class));

    @Test
    void invalidNamesNeverReachStatistics() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(statistics).build();
        for (String name : new String[]{" ", "x".repeat(10_000), "Unknown"}) {
            int expected = name.equals("Unknown") ? 404 : 400;
            for (String side : new String[]{"a", "b"}) {
                mvc.perform(get("/statistics/headToHead").param("season", "0")
                        .param("a", side.equals("a") ? name : "Ana")
                        .param("b", side.equals("b") ? name : "Ana"))
                        .andExpect(status().is(expected));
            }
        }
        verifyNoInteractions(stats);
    }

    @Test
    void invalidSeasonsNeverReachStatisticsOrResults() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(statistics, result).build();
        for (String season : new String[]{"-1", "999"}) {
            int expected = season.equals("-1") ? 400 : 404;
            mvc.perform(get("/results/totalPerDriver").param("season", season)).andExpect(status().is(expected));
            mvc.perform(get("/statistics/overview").param("season", season)).andExpect(status().is(expected));
            mvc.perform(get("/statistics/headToHead").param("season", season).param("a", "Ana").param("b", "Bea"))
                    .andExpect(status().is(expected));
            mvc.perform(post("/results/totalPerSpecificDrivers").param("season", season)
                    .contentType("application/json").content("[1,2]")).andExpect(status().is(expected));
        }
        verifyNoInteractions(stats, results);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[1,1]", "[0,1]", "[-1,1]", "[1,null]"})
    void invalidIdsNeverReachResults(String body) throws Exception {
        MockMvcBuilders.standaloneSetup(result).build()
                .perform(post("/results/totalPerSpecificDrivers").param("season", "0")
                        .contentType("application/json").content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(results);
    }

    @Test
    void nonexistentDriverIdsReturn404() throws Exception {
        // A syntactically valid ID whose driver is absent is a missing resource (404).
        MockMvcBuilders.standaloneSetup(result).build()
                .perform(post("/results/totalPerSpecificDrivers").param("season", "0")
                        .contentType("application/json").content("[999999]"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(results);
    }
}
