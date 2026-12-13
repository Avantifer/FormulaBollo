package formula.bollo.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import formula.bollo.entity.Season;
import formula.bollo.mapper.DriverMapper;
import formula.bollo.mapper.TeamMapper;
import formula.bollo.repository.*;
import formula.bollo.service.TeamService;

class TeamControllerTest {
    @Test
    void temporadaExistenteSinPilotosDevuelveUnaListaVacia() throws Exception {
        SeasonRepository seasons = mock(SeasonRepository.class);
        DriverRepository drivers = mock(DriverRepository.class);
        when(seasons.findByNumber(2)).thenReturn(new Season(2L, "Temporada", 2, 2026));
        TeamMapper mapper = Mappers.getMapper(TeamMapper.class);
        TeamService service = new TeamService(mock(ResultRepository.class), mock(SprintRepository.class),
                drivers, null, mapper, Mappers.getMapper(DriverMapper.class), null, null, null);
        TeamController controller = new TeamController(mock(TeamRepository.class), drivers, mapper, service,
                new StatisticsRequestValidator(seasons, drivers));

        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(get("/teams/withDrivers").param("season", "2"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
    }
}
