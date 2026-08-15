package com.scisketch.render.configuration;

import java.security.KeyPair;
import java.security.KeyStore;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.proc.SecurityContext;
import com.scisketch.render.filter.CsrfHeaderFilter;
import com.scisketch.render.filter.InternalAuthFilter;
import com.scisketch.render.filter.SecurityFilter;

@Configuration
public class SecurityConfig {
    @Value("${jwt.keystore.path}")
    private Resource keystorePath;

    @Value("${jwt.keystore.alias}")
    private String keyAlias;

    @Value("${jwt.keystore.storepass}")
    private String keystorePassword;

    @Value("${jwt.keystore.keypass}")
    private String keyPassword;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http,
            SecurityFilter securityFilter,
            InternalAuthFilter internalAuthFilter,
            CsrfHeaderFilter csrfHeaderFilter) throws Exception {
        http
                // Spring's token-based CSRF is disabled in favour of the custom-header requirement
                // enforced by CsrfHeaderFilter, which suits our stateless cookie-JWT SPA.
                .csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/accounts/v1/create",
                                "/auth/v1/login",
                                "/auth/v1/logout",
                                "/auth/v1/providers",
                                "/auth/v1/oauth/**",
                                "/sketch/v1/exports/download/**",
                                "/health",
                                "/actuator/**",
                                "/error")
                        .permitAll()
                        // Internal service routes are authenticated by InternalAuthFilter's
                        // shared-secret header rather than a user JWT.
                        .requestMatchers("/internal/**").hasRole("INTERNAL")
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                // Order: validate the internal shared secret first, then user JWT, then CSRF header.
                .addFilterBefore(securityFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(internalAuthFilter, SecurityFilter.class)
                .addFilterAfter(csrfHeaderFilter, SecurityFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder bCryptPasswordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public KeyPair keyPair() {
        try {
            KeyStore keyStore = KeyStore.getInstance("JKS");
            keyStore.load(keystorePath.getInputStream(), keystorePassword.toCharArray());

            RSAPrivateKey privateKey = (RSAPrivateKey) keyStore.getKey(keyAlias, keyPassword.toCharArray());
            RSAPublicKey publicKey = (RSAPublicKey) keyStore.getCertificate(keyAlias).getPublicKey();

            return new KeyPair(publicKey, privateKey);
        } catch (Exception e) {
            throw new IllegalStateException("Unable to load keystore: " + keystorePath, e);
        }
    }

    @Bean
    public JwtEncoder jwtEncoder(KeyPair keyPair) {
        RSAKey rsaKey = new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
                .privateKey((RSAPrivateKey) keyPair.getPrivate())
                .build();

        JWKSource<SecurityContext> jwkSource = new ImmutableJWKSet<>(new JWKSet(rsaKey));
        return new NimbusJwtEncoder(jwkSource);
    }

    @Bean
    public JwtDecoder jwtDecoder(KeyPair keyPair) {
        return NimbusJwtDecoder.withPublicKey((RSAPublicKey) keyPair.getPublic()).build();
    }
}
