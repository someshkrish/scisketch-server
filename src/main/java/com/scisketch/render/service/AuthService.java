package com.scisketch.render.service;

import com.scisketch.render.modal.AuthProvider;
import com.scisketch.render.modal.Password;
import com.scisketch.render.modal.UserIdentity;
import com.scisketch.render.modal.Users;
import com.scisketch.render.repository.PasswordRepository;
import com.scisketch.render.repository.UserIdentityRepository;
import com.scisketch.render.repository.UsersRepository;
import jakarta.transaction.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

@Service
public class AuthService {
    private final UsersRepository usersRepository;
    private final PasswordRepository passwordRepository;
    private final UserIdentityRepository userIdentityRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtCookieService jwtCookieService;

    public AuthService(
            UsersRepository usersRepository,
            PasswordRepository passwordRepository,
            UserIdentityRepository userIdentityRepository,
            PasswordEncoder passwordEncoder,
            JwtCookieService jwtCookieService) {
        this.usersRepository = usersRepository;
        this.passwordRepository = passwordRepository;
        this.userIdentityRepository = userIdentityRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtCookieService = jwtCookieService;
    }

    @Transactional
    public AuthSession registerManualAccount(String displayName, String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        if (usersRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new IllegalArgumentException("An account already exists for this email.");
        }

        Users user = new Users();
        user.setDisplayName(blankToFallback(displayName, normalizedEmail));
        user.setEmail(normalizedEmail);
        user = usersRepository.save(user);

        Password password = new Password();
        password.setUser(user);
        password.setPasswordHash(passwordEncoder.encode(rawPassword));
        passwordRepository.save(password);

        UserIdentity identity = new UserIdentity();
        identity.setUser(user);
        identity.setProvider(AuthProvider.MANUAL);
        identity.setProviderUserId(normalizedEmail);
        identity.setProviderEmail(normalizedEmail);
        identity.setLastLoginAt(LocalDateTime.now());
        userIdentityRepository.save(identity);

        user.setLastLoginAt(LocalDateTime.now());
        usersRepository.save(user);

        return issueSession(user);
    }

    @Transactional
    public AuthSession providerLogin(String email, String displayName, String providerUserId, String providerStr, String avatarUrl) {
        String normalizedEmail = normalizeEmail(email);
        AuthProvider provider;
        try {
            provider = AuthProvider.valueOf(providerStr.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Invalid auth provider.");
        }

        Users user = usersRepository.findByEmailIgnoreCase(normalizedEmail).orElse(null);

        if (user == null) {
            user = new Users();
            user.setDisplayName(blankToFallback(displayName, normalizedEmail));
            user.setEmail(normalizedEmail);
            user.setProfileImageUrl(avatarUrl);
            user = usersRepository.save(user);

            UserIdentity identity = new UserIdentity();
            identity.setUser(user);
            identity.setProvider(provider);
            identity.setProviderUserId(providerUserId);
            identity.setProviderEmail(normalizedEmail);
            identity.setLastLoginAt(LocalDateTime.now());
            userIdentityRepository.save(identity);
        } else {
            // Check if identity linked
            boolean linked = userIdentityRepository.findByProviderAndProviderUserId(provider, providerUserId).isPresent();
            if (!linked) {
                UserIdentity identity = new UserIdentity();
                identity.setUser(user);
                identity.setProvider(provider);
                identity.setProviderUserId(providerUserId);
                identity.setProviderEmail(normalizedEmail);
                identity.setLastLoginAt(LocalDateTime.now());
                userIdentityRepository.save(identity);
            }
            // Update avatar if missing
            if ((user.getProfileImageUrl() == null || user.getProfileImageUrl().isBlank()) && avatarUrl != null) {
                user.setProfileImageUrl(avatarUrl);
                usersRepository.save(user);
            }
        }

        touchLogin(user, provider, providerUserId);
        return issueSession(user);
    }

    @Transactional
    public AuthSession login(String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        Users user = usersRepository.findByEmailIgnoreCase(normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password."));

        Password password = passwordRepository.findById(user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Invalid email or password."));

        if (!passwordEncoder.matches(rawPassword, password.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid email or password.");
        }

        touchLogin(user, AuthProvider.MANUAL, normalizedEmail);
        return issueSession(user);
    }

    @Transactional
    public void logout(String userId) {
        usersRepository.findById(userId).ifPresent(user -> {
            user.setSessionVersion(user.getSessionVersion() + 1);
            usersRepository.save(user);
        });
    }

    @Transactional
    public AuthProfile getProfile(String userId) {
        Users user = usersRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("User not found."));
        return buildProfile(user);
    }

    private AuthSession issueSession(Users user) {
        List<AuthProvider> providers = userIdentityRepository.findByUserOrderByCreatedAtAsc(user)
                .stream()
                .map(UserIdentity::getProvider)
                .distinct()
                .toList();

        String token = jwtCookieService.createToken(user, providers);
        return new AuthSession(token, buildProfile(user));
    }

    private AuthProfile buildProfile(Users user) {
        List<String> providers = userIdentityRepository.findByUserOrderByCreatedAtAsc(user)
                .stream()
                .map(UserIdentity::getProvider)
                .distinct()
                .map(Enum::name)
                .toList();

        return new AuthProfile(
                user.getId(),
                user.getDisplayName(),
                user.getEmail(),
                user.getProfileImageUrl(),
                providers,
                user.getRole().name()
        );
    }

    private void touchLogin(Users user, AuthProvider provider, String providerUserId) {
        LocalDateTime now = LocalDateTime.now();
        user.setLastLoginAt(now);
        usersRepository.save(user);

        userIdentityRepository.findByProviderAndProviderUserId(provider, providerUserId)
                .ifPresent(identity -> {
                    identity.setLastLoginAt(now);
                    userIdentityRepository.save(identity);
                });
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Email is required.");
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String blankToFallback(String displayName, String email) {
        if (displayName != null && !displayName.isBlank()) {
            return displayName.trim();
        }
        int split = email.indexOf('@');
        return split > 0 ? email.substring(0, split) : email;
    }

    public record AuthSession(String token, AuthProfile profile) {
    }

    public record AuthProfile(
            String id,
            String displayName,
            String email,
            String avatarUrl,
            List<String> providers,
            String role) {
    }
}
