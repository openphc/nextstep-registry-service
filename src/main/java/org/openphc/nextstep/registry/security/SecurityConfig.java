package org.openphc.nextstep.registry.security;

import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.proc.SecurityContext;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.MalformedURLException;
import org.openphc.nextstep.registry.api.ApiError;
import org.openphc.nextstep.registry.api.ApiExceptionHandler.ErrorMessage;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every API call needs the access token issued by user-service (OPHC-185): ES256 only, checked
 * against user-service's JWKS, with issuer and audience validated. Only the health probes are open.
 */
@Configuration
public class SecurityConfig {

    @ConfigurationProperties("nextstep.auth")
    public record AuthProperties(String issuer, String audience, String jwksUri) {}

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Bean
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health/**").permitAll()
                        .anyRequest().authenticated())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable()) // bearer tokens only, no cookies
                .oauth2ResourceServer(o -> o
                        .jwt(j -> {})
                        .authenticationEntryPoint((req, res, e) -> write(res, ApiError.UNAUTHENTICATED)))
                .exceptionHandling(e -> e.accessDeniedHandler((req, res, ex) -> write(res, ApiError.FORBIDDEN)))
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(AuthProperties props) throws MalformedURLException, URISyntaxException {
        // Keep the last good key set if user-service is down, so its outage does not reject every token.
        JWKSource<SecurityContext> keys = JWKSourceBuilder.create(new URI(props.jwksUri()).toURL())
                .cache(true)
                .refreshAheadCache(true)
                .outageTolerantForever()
                .build();
        return decoder(keys, props.issuer(), props.audience());
    }

    public static JwtDecoder decoder(JWKSource<SecurityContext> keys, String issuer, String audience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSource(keys).jwsAlgorithm(SignatureAlgorithm.ES256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience)
                        ? OAuth2TokenValidatorResult.success() : invalid("wrong audience"),
                // The default timestamp check skips a token with no exp; such a token would never expire.
                jwt -> jwt.getExpiresAt() != null && jwt.getSubject() != null
                        ? OAuth2TokenValidatorResult.success() : invalid("exp and sub are required")));
        return decoder;
    }

    private static OAuth2TokenValidatorResult invalid(String why) {
        return OAuth2TokenValidatorResult.failure(new org.springframework.security.oauth2.core.OAuth2Error("invalid_token", why, null));
    }

    private static void write(jakarta.servlet.http.HttpServletResponse res, ApiError error) throws java.io.IOException {
        res.setStatus(error.status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        JSON.writeValue(res.getOutputStream(),
                new ErrorMessage(System.currentTimeMillis(), false, error.code, error.message, error.name()));
    }
}
