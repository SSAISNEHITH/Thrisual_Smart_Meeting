package com.example.meetingminutes.services;

import com.example.meetingminutes.dto.AuthDtos.*;
import com.example.meetingminutes.exception.ApiException;
import com.example.meetingminutes.model.UserEntity;
import com.example.meetingminutes.repository.UserRepository;
import com.example.meetingminutes.util.SecuritySanitizer;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuthService {

    private final UserRepository userRepo;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepo, PasswordEncoder passwordEncoder) {
        this.userRepo = userRepo;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional(readOnly = true)
    public AuthStatusResponse getStatus(Authentication auth, HttpServletRequest request) {
        boolean hasUsers = userRepo.count() > 0;
        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        String token = csrf != null ? csrf.getToken() : null;

        if (auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof UserDto userDto) {
            return new AuthStatusResponse(hasUsers, true, userDto, token);
        }
        return new AuthStatusResponse(hasUsers, false, null, token);
    }

    @Transactional
    public AuthResponse registerOwner(RegisterRequest req, HttpServletRequest request) {
        if (userRepo.count() > 0) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REGISTRATION_CLOSED",
                    "An owner account already exists for this workspace. Please sign in.");
        }
        String email = req.email().trim().toLowerCase();
        String displayName = SecuritySanitizer.sanitizeSingleLine(req.displayName());
        if (displayName.length() < 2) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Display name must be at least 2 characters.");
        }

        UserEntity user = new UserEntity(
                UUID.randomUUID().toString(),
                email,
                displayName,
                passwordEncoder.encode(req.password()),
                Instant.now().toString()
        );
        userRepo.save(user);

        UserDto dto = new UserDto(user.getId(), user.getEmail(), user.getDisplayName());
        String csrf = establishSession(dto, request);
        return new AuthResponse(dto, csrf);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest req, HttpServletRequest request) {
        String email = req.email().trim().toLowerCase();
        UserEntity user = userRepo.findByEmailIgnoreCase(email).orElse(null);

        // Uniform error message avoids account enumeration
        if (user == null || !passwordEncoder.matches(req.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid email or password.");
        }

        UserDto dto = new UserDto(user.getId(), user.getEmail(), user.getDisplayName());
        String csrf = establishSession(dto, request);
        return new AuthResponse(dto, csrf);
    }

    public void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }

    public static String requireUserId(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof UserDto dto)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        return dto.id();
    }

    private String establishSession(UserDto dto, HttpServletRequest request) {
        // Rotate session on auth to prevent session fixation
        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate();
        }

        UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                dto, null, List.of(new SimpleGrantedAuthority("ROLE_OWNER")));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authToken);
        SecurityContextHolder.setContext(context);

        HttpSession newSession = request.getSession(true);
        newSession.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);

        CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        return csrf != null ? csrf.getToken() : null;
    }
}
