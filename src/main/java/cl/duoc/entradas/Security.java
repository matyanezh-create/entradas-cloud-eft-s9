package cl.duoc.entradas;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class Security {
    @Bean
    JwtDecoder jwtDecoder(Entradas.Settings settings) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(settings.jwks()).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(settings.issuer()),
                jwt -> validClaims(jwt, settings) ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"))));
        return decoder;
    }

    static boolean validClaims(Jwt jwt, Entradas.Settings settings) {
        String scope = jwt.getClaimAsString("scp");
        String policy = jwt.getClaimAsString("tfp");
        if (policy == null) {
            policy = jwt.getClaimAsString("acr");
        }
        String subject = jwt.getClaimAsString(settings.subjectClaim());
        return jwt.getExpiresAt() != null && jwt.getAudience() != null
                && jwt.getAudience().contains(settings.audience())
                && scope != null && List.of(scope.split("\\s+")).contains(settings.scope())
                && settings.policy().equalsIgnoreCase(policy)
                && subject != null && !subject.isBlank() && subject.length() <= 150;
    }

    @Bean
    SecurityFilterChain ticketSecurity(HttpSecurity http, Entradas.Settings settings) throws Exception {
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                    .requestMatchers(HttpMethod.GET,"/web.html").permitAll()
                    .requestMatchers(HttpMethod.GET,"/api/eventos").hasAnyRole("DESCARGA","OPERACION")
                    .requestMatchers(HttpMethod.POST,"/api/eventos").hasRole("OPERACION")
                    .requestMatchers(HttpMethod.POST,"/api/compras").hasRole("DESCARGA")
                    .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/tickets/descarga").hasRole("DESCARGA")
                    .requestMatchers("/api/tickets", "/api/tickets/**", "/api/eventos/*/estadisticas",
                            "/api/cola/procesar", "/actuator/health").hasRole("OPERACION")
                    .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(token -> {
                    String role = token.getClaimAsString(settings.roleClaim());
                    Collection<SimpleGrantedAuthority> authorities = List.of();
                    if (role != null && Set.of("DESCARGA", "OPERACION").contains(role)) {
                        authorities = List.of(new SimpleGrantedAuthority("ROLE_" + role));
                    }
                    return new JwtAuthenticationToken(token, authorities,
                            token.getClaimAsString(settings.subjectClaim()));
                }))).build();
    }
}


