package formula.bollo.config;

import java.util.List;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.StringUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import formula.bollo.utils.Constants;
import formula.bollo.utils.ResultsVersion;

@Configuration
public class CorsConfig {
    @Value("${app.allowed-origins:" + Constants.PRODUCTION_FRONTEND + "}")
    private String allowedOrigins = Constants.PRODUCTION_FRONTEND;

    static List<String> parseAllowedOrigins(String origins) {
        return Arrays.stream(origins.split(","))
                .map(String::trim).map(origin -> StringUtils.trimTrailingCharacter(origin, '/'))
                .filter(origin -> !origin.isEmpty()).toList();
    }

    @Bean
    public UrlBasedCorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration().applyPermitDefaultValues();
        configuration.setAllowedOrigins(parseAllowedOrigins(allowedOrigins));
        configuration.setAllowedMethods(List.of("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of(JwtConfig.DEVICE_TOKEN_HEADER, ResultsVersion.HEADER));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
