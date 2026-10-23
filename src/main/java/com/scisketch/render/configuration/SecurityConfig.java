package com.scisketch.render.configuration;

import java.security.KeyPair;
import java.security.KeyStore;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.session.DisableEncodeUrlFilter;

import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.proc.SecurityContext;
import com.scisketch.render.filter.AllowlistCorsFilter;
import com.scisketch.render.filter.ApiTokenAuthFilter;
import com.scisketch.render.filter.CsrfHeaderFilter;
import com.scisketch.render.filter.InternalAuthFilter;
import com.scisketch.render.filter.SecurityFilter;
import com.scisketch.render.filter.access.GuestAccessResolver;
import com.scisketch.render.security.apitoken.ApiTokenAuthentication;
import com.scisketch.render.security.apitoken.TokenScopeResolver;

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
            CsrfHeaderFilter csrfHeaderFilter,
            AllowlistCorsFilter allowlistCorsFilter,
            ApiTokenAuthFilter apiTokenAuthFilter,
            GuestAccessResolver guestAccessResolver,
            TokenScopeResolver tokenScopeResolver) throws Exception {
        http
                // Spring's token-based CSRF is disabled in favour of the custom-header requirement
                // enforced by CsrfHeaderFilter, which suits our stateless cookie-JWT SPA.
                .csrf(csrf -> csrf.disable())
                .formLogin(form -> form.disable())
                .httpBasic(basic -> basic.disable())
                // Spring's classic "anonymousUser" principal is a trap for this app's model: with
                // it left enabled, any GUEST_ACCESSIBLE endpoint that reaches @AuthenticationPrincipal
                // without SecurityFilter having set a real authentication gets a non-null
                // "anonymousUser" string instead of null, silently defeating every userId == null
                // guest-vs-signed-in check in those handlers. Disabling it makes an absent
                // authentication genuinely null everywhere, and makes the AUTH_REQUIRED branch of
                // guestAwareAuthorization below a real check instead of one that only works because
                // SecurityFilter happens to reject first.
                .anonymous(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Internal service routes are authenticated by InternalAuthFilter's
                        // shared-secret header rather than a user JWT.
                        .requestMatchers("/internal/**").hasRole("INTERNAL")
                        .requestMatchers("/admin/**").hasRole("ADMIN")
                        // Everything else defers to the SAME GuestAccessResolver that
                        // SecurityFilter reads -- a @PublicEndpoint/@GuestAccessible method
                        // is permitted here regardless of auth state, so this layer and
                        // SecurityFilter can never drift out of sync again. No literal path
                        // list to maintain: annotate the endpoint, not this class.
                        .anyRequest().access(guestAwareAuthorization(guestAccessResolver, tokenScopeResolver)))
                // Order: validate the internal shared secret first, then user JWT, then CSRF header.
                .addFilterBefore(securityFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(internalAuthFilter, SecurityFilter.class)
                // Bearer API tokens (MCP server). Runs before SecurityFilter, which steps aside
                // for any request this filter authenticated.
                .addFilterBefore(apiTokenAuthFilter, SecurityFilter.class)
                .addFilterAfter(csrfHeaderFilter, SecurityFilter.class)
                // First in the chain, so a pre-flight from an allow-listed cross-site client (cors.allowed-origins)
                // is answered before any authentication filter can turn it into a 401. No-op when the list is empty.
                .addFilterBefore(allowlistCorsFilter, DisableEncodeUrlFilter.class);

        return http.build();
    }

    private AuthorizationManager<RequestAuthorizationContext> guestAwareAuthorization(
            GuestAccessResolver guestAccessResolver, TokenScopeResolver tokenScopeResolver) {
        return (authentication, context) -> {
            GuestAccessResolver.AccessMode mode = guestAccessResolver.resolve(context.getRequest());
            if (mode == GuestAccessResolver.AccessMode.PUBLIC) {
                return new AuthorizationDecision(true);
            }
            // An API-token caller is only ever allowed onto handlers that opted in with
            // @TokenScope and that the token's scopes cover -- including guest-accessible ones,
            // because once a token authenticates, the controller treats the caller as signed in.
            if (authentication.get() instanceof ApiTokenAuthentication tokenAuth) {
                return new AuthorizationDecision(tokenScopeResolver.isAllowed(context.getRequest(), tokenAuth));
            }
            if (mode != GuestAccessResolver.AccessMode.AUTH_REQUIRED) {
                return new AuthorizationDecision(true);
            }
            return new AuthorizationDecision(authentication.get() != null && authentication.get().isAuthenticated());
        };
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
