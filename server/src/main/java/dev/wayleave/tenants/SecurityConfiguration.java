package dev.wayleave.tenants;

import dev.wayleave.web.Problems;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Optional;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** Every call needs an API key with the role for what it does (docs/adr/0003). */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    @Bean
    SecurityFilterChain api(HttpSecurity http, ApiKeys keys, JsonMapper json) throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        // The server itself ends a stream or reports an error. The request was checked when it came in.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR, DispatcherType.INCLUDE)
                        .permitAll()
                        // On a port of their own that is not published.
                        .requestMatchers(EndpointRequest.toAnyEndpoint())
                        .permitAll()
                        .requestMatchers("/openapi/**", "/docs", "/swagger-ui/**")
                        .permitAll()
                        .requestMatchers("/v1/keys/**")
                        .hasRole(Role.ADMIN.name())
                        .requestMatchers(HttpMethod.PUT, "/v1/schema")
                        .hasRole(Role.ADMIN.name())
                        .requestMatchers(HttpMethod.POST, "/v1/schema/preview")
                        .hasRole(Role.ADMIN.name())
                        .requestMatchers("/v1/audit", "/v1/schema/versions")
                        .hasRole(Role.ADMIN.name())
                        .requestMatchers(HttpMethod.POST, "/v1/relationships/write")
                        .hasRole(Role.WRITER.name())
                        .requestMatchers(
                                HttpMethod.POST, "/v1/check", "/v1/expand", "/v1/list-resources", "/v1/list-subjects")
                        .hasRole(Role.READER.name())
                        .requestMatchers(HttpMethod.GET, "/v1/**")
                        .hasRole(Role.READER.name())
                        .anyRequest()
                        .denyAll())
                .addFilterBefore(new KeyFilter(keys, json), AuthorizationFilter.class)
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, error) -> {
                            response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
                            write(
                                    json,
                                    response,
                                    HttpStatus.UNAUTHORIZED,
                                    "unauthenticated",
                                    "A valid API key is required.");
                        })
                        .accessDeniedHandler((request, response, error) -> write(
                                json, response, HttpStatus.FORBIDDEN, "forbidden", "The API key does not allow this.")))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies are used, so there is nothing that a foreign site could abuse.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    /** Keys are the only way in. Without this bean Spring Boot adds a user with a generated password. */
    @Bean
    AuthenticationManager noOtherWayIn() {
        return authentication -> {
            throw new AuthenticationServiceException("Only API keys are accepted");
        };
    }

    /** Finds out who the key belongs to. A request without a valid key goes on as nobody and is refused later. */
    private static final class KeyFilter extends OncePerRequestFilter {

        private static final String BEARER = "Bearer ";

        private final ApiKeys keys;
        private final JsonMapper json;

        KeyFilter(ApiKeys keys, JsonMapper json) {
            this.keys = keys;
            this.json = json;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith(BEARER)) {
                Optional<Caller> caller;
                try {
                    caller = keys.caller(header.substring(BEARER.length()));
                } catch (DataAccessException | CannotCreateTransactionException e) {
                    logger.warn("Could not look up an API key: " + e.getMessage());
                    write(json, response, HttpStatus.SERVICE_UNAVAILABLE, "busy", "The key cannot be checked now.");
                    return;
                }
                caller.ifPresent(SecurityConfiguration::remember);
            }
            chain.doFilter(request, response);
        }
    }

    private static void remember(Caller caller) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                caller,
                null,
                Arrays.stream(Role.values())
                        .filter(role -> role.compareTo(caller.role()) <= 0)
                        .map(role -> new SimpleGrantedAuthority("ROLE_" + role.name()))
                        .toList()));
        SecurityContextHolder.setContext(context);
    }

    private static void write(
            JsonMapper json, HttpServletResponse response, HttpStatus status, String code, String detail)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), Problems.problem(status, code, status.getReasonPhrase(), detail));
    }
}
