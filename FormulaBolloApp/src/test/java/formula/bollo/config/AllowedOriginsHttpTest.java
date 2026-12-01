package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Clock;
import java.util.HashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.config.annotation.ServletWebSocketHandlerRegistry;
import org.springframework.web.socket.server.support.OriginHandshakeInterceptor;
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler;

import formula.bollo.service.CacheService;

@Execution(ExecutionMode.SAME_THREAD)
@SpringJUnitConfig(AllowedOriginsContract.Config.class)
@WebAppConfiguration
@TestPropertySource(properties = "jwt.secret=0123456789012345678901234567890123456789012345678901234567890123")
abstract class AllowedOriginsContract {
    @Autowired WebApplicationContext context;
    @Autowired WebSocketConfig websocket;
    MockMvc mvc;

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    void assertCors(String origin, boolean allowed) throws Exception {
        var response = mvc.perform(options("/account/login").servletPath("/account/login")
                .header("Origin", origin).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Content-Type"))
                .andExpect(status().is(allowed ? 200 : 403))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        if (allowed) response.andExpect(header().string("Access-Control-Allow-Origin", origin));
        else response.andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    void assertHandshake(String origin, boolean allowed) throws Exception {
        // Ejecuta el interceptor de la ruta real registrada, sin abrir conexiones ni sockets.
        var registry = new ServletWebSocketHandlerRegistry();
        websocket.registerWebSocketHandlers(registry);
        var mapping = registry.getHandlerMapping();
        mapping.setPatternParser(null);
        try (var application = new StaticApplicationContext()) {
            mapping.setApplicationContext(application);
            var request = new MockHttpServletRequest("GET", "/ws/cache-version");
            request.addHeader("Origin", origin);
            var handler = (WebSocketHttpRequestHandler) mapping.getHandler(request).getHandler();
            var interceptor = (OriginHandshakeInterceptor) handler.getHandshakeInterceptors().stream()
                    .filter(OriginHandshakeInterceptor.class::isInstance).findFirst().orElseThrow();
            var handshakeResponse = new MockHttpServletResponse();
            assertEquals(allowed, interceptor.beforeHandshake(new ServletServerHttpRequest(request),
                    new ServletServerHttpResponse(handshakeResponse), handler.getWebSocketHandler(), new HashMap<>()));
            if (!allowed) assertEquals(403, handshakeResponse.getStatus());
        }
    }

    @TestConfiguration
    @Import({JwtHttpSecurityTest.Config.class, WebSocketConfig.class})
    static class Config {
        @Bean CacheService cacheService() { return mock(CacheService.class); }
        @Bean Clock clock() { return Clock.systemUTC(); }
    }
}

class AllowedOriginsHttpTest extends AllowedOriginsContract {
    @ParameterizedTest
    @CsvSource({"https://formulabollo.es,true", "http://localhost:4200,false", "https://foreign.example,false"})
    void defaultCorsOriginsAreProductionOnly(String origin, boolean allowed) throws Exception {
        assertCors(origin, allowed);
    }

    @ParameterizedTest
    @CsvSource({"https://formulabollo.es,true", "http://localhost:4200,false", "https://foreign.example,false"})
    void defaultWebSocketOriginsAreProductionOnly(String origin, boolean allowed) throws Exception {
        assertHandshake(origin, allowed);
    }
}

@TestPropertySource(properties = "app.allowed-origins= http://localhost:4200/ , , https://preview.example/// ,")
class AllowedOriginsOverrideHttpTest extends AllowedOriginsContract {
    @ParameterizedTest
    @CsvSource({"http://localhost:4200,true", "https://preview.example,true", "https://formulabollo.es,false", "https://foreign.example,false"})
    void propertyOverridesCorsOrigins(String origin, boolean allowed) throws Exception {
        assertCors(origin, allowed);
    }

    @ParameterizedTest
    @CsvSource({"http://localhost:4200,true", "https://preview.example,true", "https://formulabollo.es,false", "https://foreign.example,false"})
    void samePropertyOverridesWebSocketOrigins(String origin, boolean allowed) throws Exception {
        assertHandshake(origin, allowed);
    }
}
