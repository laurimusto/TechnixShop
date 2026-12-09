package com.config;


import com.security.JwtAuthenticationFilter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtFilter;

    @Value("${app.frontend.url}")
    private String frontendUrl;

    public SecurityConfig(JwtAuthenticationFilter jwtFilter) {
        this.jwtFilter = jwtFilter;
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Deny by default: only the routes listed here are public, everything else needs a
                // valid access token. A new endpoint is therefore protected unless someone opens it on purpose.
                .authorizeHttpRequests(auth -> auth
                        // sign-in flows: the caller has no access token yet
                        // (/refresh uses the HttpOnly cookie, /logout must work even with an expired token)
                        .requestMatchers(HttpMethod.POST,
                                "/register", "/login", "/login/2fa", "/googlelogin", "/refresh", "/logout",
                                "/forgot-password", "/reset-password", "/confirm-email").permitAll()
                        // catalog browsing is public
                        .requestMatchers(HttpMethod.GET, "/categories", "/search", "/search/suggestions").permitAll()
                        // Docker health check and monitoring; only health is exposed (application.properties)
                        .requestMatchers(HttpMethod.GET, "/actuator/health").permitAll()
                        // cart works for guests too: no jwt = guest, identified by the cart cookie.
                        // an expired jwt still gets 401 from the filter, so it never falls back to a guest cart
                        .requestMatchers("/cart", "/cart/**").permitAll()
                        // Spring forwards unhandled errors here; blocking it would turn every error into 401
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                // with form/basic login disabled Spring would answer 403; 401 is the correct
                // "you are not logged in" status, and it's what tells the frontend to refresh
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)));

        http.addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    // Credentialed CORS (needed so the browser sends/receives the refreshToken cookie) requires
    // an explicit origin - can't use "*" once allowCredentials(true) is set.
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(List.of(frontendUrl));
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
