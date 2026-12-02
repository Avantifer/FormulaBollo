package formula.bollo.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class CorsConfigTest {

    @Test
    void parseAllowedOriginsTrimsTrailingSlashesAndDropsBlankEntries() {
        assertEquals(List.of("https://example.com", "https://example.com/path//part"),
                CorsConfig.parseAllowedOrigins(" https://example.com////, ,https://example.com/path//part///,, / "));
        assertEquals(List.of(), CorsConfig.parseAllowedOrigins(" , ,///,"));
    }
}
