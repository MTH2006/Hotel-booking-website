package com.hotelbooking.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.dto.AuthRequest;
import com.hotelbooking.dto.AuthResponse;
import com.hotelbooking.model.EmailVerificationOtp;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.EmailVerificationOtpRepository;
import com.hotelbooking.repository.PasswordResetTokenRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class AuthServiceTest {

    private UserRepository userRepository;
    private AuthTokenService tokenService;
    private PasswordService passwordService;
    private PasswordResetTokenRepository resetTokenRepository;
    private EmailVerificationOtpRepository otpRepository;
    private EmailService emailService;
    private EmailVerificationService emailVerificationService;
    private AuthService authService;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        tokenService = mock(AuthTokenService.class);
        passwordService = mock(PasswordService.class);
        resetTokenRepository = mock(PasswordResetTokenRepository.class);
        otpRepository = mock(EmailVerificationOtpRepository.class);
        emailService = mock(EmailService.class);
        emailVerificationService = new EmailVerificationService(
                otpRepository,
                userRepository,
                emailService,
                new ObjectMapper(),
                "unit-test-secret-at-least-32-characters-long"
        );
        authService = new AuthService(
                userRepository,
                tokenService,
                passwordService,
                resetTokenRepository,
                emailVerificationService
        );
    }

    @Test
    void testRegisterIssuesOtpWithoutJwtAndSavesUnverifiedUser() {
        AuthRequest req = new AuthRequest();
        req.setName("Test User");
        req.setEmail("test@example.com");
        req.setPassword("Password123");

        when(userRepository.existsByEmail("test@example.com")).thenReturn(false);
        when(passwordService.hash("Password123")).thenReturn("hashedPassword");
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(42L);
            return u;
        });
        when(otpRepository.findTopByUserIdOrderByCreatedAtDesc(42L)).thenReturn(Optional.empty());
        when(otpRepository.countByUserIdAndCreatedAtAfter(eq(42L), any(LocalDateTime.class))).thenReturn(0L);
        when(otpRepository.save(any(EmailVerificationOtp.class))).thenAnswer(inv -> inv.getArgument(0));

        AuthResponse resp = authService.register(req, "127.0.0.1");
        assertTrue(resp.isSuccess());
        assertNull(resp.getToken(), "JWT must NOT be issued before email OTP verification");
        assertTrue(Boolean.TRUE.equals(resp.getVerificationRequired()));
        assertFalse(Boolean.TRUE.equals(resp.getEmailVerified()));
        assertNotNull(resp.getVerificationToken());
        assertEquals("test@example.com", resp.getUser().getEmail());

        ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, times(1)).sendVerificationOtpEmail(eq("test@example.com"), eq("Test User"), otpCaptor.capture(), eq(5));
        assertTrue(otpCaptor.getValue().matches("^\\d{6}$"));

        ArgumentCaptor<EmailVerificationOtp> otpEntityCaptor = ArgumentCaptor.forClass(EmailVerificationOtp.class);
        verify(otpRepository, times(1)).save(otpEntityCaptor.capture());
        assertNotEquals(otpCaptor.getValue(), otpEntityCaptor.getValue().getOtpHash(), "OTP must be hashed, never plaintext");
        verify(tokenService, never()).issue(any());
    }

    @Test
    void testRegisterDuplicateEmail() {
        AuthRequest req = new AuthRequest();
        req.setEmail("duplicate@example.com");
        req.setPassword("Password123");

        when(userRepository.existsByEmail("duplicate@example.com")).thenReturn(true);

        AuthResponse resp = authService.register(req);
        assertFalse(resp.isSuccess());
        verify(userRepository, never()).save(any(User.class));
        verify(emailService, never()).sendVerificationOtpEmail(any(), any(), any(), anyInt());
    }

    @Test
    void testLoginBlockedWhenEmailNotVerified() {
        AuthRequest req = new AuthRequest();
        req.setEmail("unverified@example.com");
        req.setPassword("Password123");

        User user = new User("uuid_unv", "Pending User", "unverified@example.com", "hashedPassword", "0901234567", "USER");
        user.setId(99L);
        user.setEmailVerified(false);
        when(userRepository.findByEmail("unverified@example.com")).thenReturn(Optional.of(user));
        when(passwordService.matches("Password123", "hashedPassword")).thenReturn(true);
        when(otpRepository.findTopByUserIdOrderByCreatedAtDesc(99L)).thenReturn(Optional.empty());

        AuthResponse resp = authService.login(req);
        assertFalse(resp.isSuccess());
        assertNull(resp.getToken());
        assertTrue(Boolean.TRUE.equals(resp.getVerificationRequired()));
        assertNotNull(resp.getVerificationToken());
        verify(tokenService, never()).issue(any());
    }

    @Test
    void testLoginSuccessForVerifiedUser() {
        AuthRequest req = new AuthRequest();
        req.setEmail("login@example.com");
        req.setPassword("Password123");

        User user = new User("uuid_1", "Login User", "login@example.com", "hashedPassword", "0901234567", "USER");
        when(userRepository.findByEmail("login@example.com")).thenReturn(Optional.of(user));
        when(passwordService.matches("Password123", "hashedPassword")).thenReturn(true);
        when(tokenService.issue(user)).thenReturn("mock_token");

        AuthResponse resp = authService.login(req);
        assertTrue(resp.isSuccess());
        assertNotNull(resp.getToken());
    }

    @Test
    void testLoginLockedUser() {
        AuthRequest req = new AuthRequest();
        req.setEmail("locked@example.com");
        req.setPassword("Password123");

        User user = new User("uuid_2", "Locked User", "locked@example.com", "hashedPassword", "0901234567", "USER");
        user.setActive(false);
        when(userRepository.findByEmail("locked@example.com")).thenReturn(Optional.of(user));

        AuthResponse resp = authService.login(req);
        assertFalse(resp.isSuccess());
    }
}
