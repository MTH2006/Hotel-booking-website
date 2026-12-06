package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.EmailVerificationOtp;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.EmailVerificationOtpRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.service.EmailService;
import com.hotelbooking.service.EmailVerificationService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Kiểm thử tích hợp toàn bộ 12 kịch bản Email OTP Verification:
 * đăng ký hợp lệ, gửi email, xác thực đúng/sai, hết hạn, khóa sau 5 lần sai,
 * gửi lại OTP (cooldown 60s + vô hiệu hóa OTP cũ), không cho dùng lại OTP,
 * trùng email, chặn đăng nhập khi chưa xác thực, đăng nhập sau xác thực,
 * và cô lập OTP giữa 2 tài khoản độc lập + bảo vệ tài khoản cũ.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class EmailVerificationIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private EmailVerificationOtpRepository otpRepository;
    @Autowired private EmailVerificationService verificationService;
    @Autowired private PasswordService passwordService;

    @SpyBean
    private EmailService emailService;

    private String uniqueEmail(String prefix) {
        return prefix + "_" + System.nanoTime() + "@hestora-test.vn";
    }

    @Test
    void registerVerifyLoginAndPreventOtpReuse() throws Exception {
        String email = uniqueEmail("valid");

        // 1 & 2. Đăng ký hợp lệ + kiểm tra email OTP được gửi qua EmailService + không cấp JWT
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Khách Mới",
                                "email", email,
                                "phone", "0901234567",
                                "password", "Secret@123"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.verificationRequired").value(true))
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andExpect(jsonPath("$.verificationToken").isNotEmpty())
                .andReturn();

        JsonNode regJson = objectMapper.readTree(regRes.getResponse().getContentAsString());
        assertTrue(regJson.path("token").isNull(), "JWT must not be issued prior to OTP verification");
        String verificationToken = regJson.get("verificationToken").asText();

        // Challenge token cannot be used as JWT on /api/auth/me
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + verificationToken))
                .andExpect(status().isUnauthorized());

        ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendVerificationOtpEmail(eq(email), eq("Khách Mới"), otpCaptor.capture(), eq(5));
        String issuedOtp = otpCaptor.getValue();
        assertTrue(issuedOtp.matches("^\\d{6}$"));
        assertFalse(regRes.getResponse().getContentAsString().contains(issuedOtp), "OTP must never appear in API response");

        User created = userRepository.findByEmail(email).orElseThrow();
        assertFalse(created.isEmailVerified());
        EmailVerificationOtp savedOtp = otpRepository.findTopByUserIdAndUsedFalseOrderByCreatedAtDesc(created.getId()).orElseThrow();
        assertNotEquals(issuedOtp, savedOtp.getOtpHash(), "OTP must be hashed in DB");

        // 9. Đăng ký trùng email bị từ chối
        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Dup",
                                "email", email,
                                "password", "Secret@123"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 10. Đăng nhập khi chưa xác thực bị chặn (403, không cấp JWT)
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Secret@123"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.verificationRequired").value(true))
                .andExpect(jsonPath("$.token").doesNotExist());

        // 3. Nhập OTP chính xác
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", issuedOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.emailVerified").value(true));

        assertTrue(userRepository.findById(created.getId()).orElseThrow().isEmailVerified());

        // 8. Không thể tái sử dụng OTP đã xác thực
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", issuedOtp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 11. Đăng nhập thành công sau khi xác thực
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Secret@123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.token").isNotEmpty());
    }

    @Test
    void wrongOtpLocksAfterFiveAttemptsAndExpiredOtpFails() throws Exception {
        String email = uniqueEmail("attempts");
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Attempt Tester",
                                "email", email,
                                "password", "Secret@123"))))
                .andExpect(status().isCreated())
                .andReturn();
        String verificationToken = objectMapper.readTree(regRes.getResponse().getContentAsString()).get("verificationToken").asText();

        ArgumentCaptor<String> otpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendVerificationOtpEmail(eq(email), eq("Attempt Tester"), otpCaptor.capture(), eq(5));
        String realOtp = otpCaptor.getValue();
        String wrongOtp = "000000".equals(realOtp) ? "111111" : "000000";

        // 4. Nhập sai lần 1..4
        for (int attempt = 1; attempt <= 4; attempt++) {
            mockMvc.perform(post("/api/auth/verify-email-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "verificationToken", verificationToken,
                                    "otp", wrongOtp))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("OTP_INVALID"))
                    .andExpect(jsonPath("$.remainingAttempts").value(5 - attempt));
        }

        // 6. Nhập sai lần thứ 5 -> vô hiệu hóa OTP
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", wrongOtp))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("OTP_MAX_ATTEMPTS"));

        // Dù nhập lại OTP đúng trước đó vẫn thất bại vì đã bị vô hiệu hóa
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", realOtp))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 5. OTP hết hạn
        User u = userRepository.findByEmail(email).orElseThrow();
        EmailVerificationOtp expiredOtp = new EmailVerificationOtp(
                u.getId(),
                verificationService.hashOtp(u.getId(), email, "555666"),
                LocalDateTime.now().minusMinutes(1));
        otpRepository.save(expiredOtp);

        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", verificationToken,
                                "otp", "555666"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("OTP_EXPIRED"));
    }

    @Test
    void resendCooldownInvalidatesOldOtpAndAccountsAreIsolated() throws Exception {
        String emailA = uniqueEmail("usera");
        String emailB = uniqueEmail("userb");

        MvcResult regA = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "User A", "email", emailA, "password", "Secret@123"))))
                .andExpect(status().isCreated())
                .andReturn();
        String tokenA = objectMapper.readTree(regA.getResponse().getContentAsString()).get("verificationToken").asText();

        MvcResult regB = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("name", "User B", "email", emailB, "password", "Secret@123"))))
                .andExpect(status().isCreated())
                .andReturn();
        String tokenB = objectMapper.readTree(regB.getResponse().getContentAsString()).get("verificationToken").asText();

        ArgumentCaptor<String> otpCaptorA = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendVerificationOtpEmail(eq(emailA), eq("User A"), otpCaptorA.capture(), eq(5));
        String otpA1 = otpCaptorA.getValue();

        ArgumentCaptor<String> otpCaptorB = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendVerificationOtpEmail(eq(emailB), eq("User B"), otpCaptorB.capture(), eq(5));
        String otpB = otpCaptorB.getValue();

        // 12. Hai tài khoản độc lập không thể dùng nhầm OTP của nhau (kể cả gửi kèm email giả mạo)
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", tokenB,
                                "email", emailA,
                                "otp", otpA1.equals(otpB) ? "999888" : otpA1))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // 7. Cooldown 60s chặn spam resend ngay lập tức
        mockMvc.perform(post("/api/auth/resend-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", tokenA))))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.success").value(false));

        // Mô phỏng đã qua 60s cho phép gửi lại OTP
        User userA = userRepository.findByEmail(emailA).orElseThrow();
        EmailVerificationOtp latestA = otpRepository.findTopByUserIdOrderByCreatedAtDesc(userA.getId()).orElseThrow();
        latestA.setCreatedAt(LocalDateTime.now().minusSeconds(65));
        otpRepository.save(latestA);

        MvcResult resendRes = mockMvc.perform(post("/api/auth/resend-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("verificationToken", tokenA))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();
        String refreshedTokenA = objectMapper.readTree(resendRes.getResponse().getContentAsString()).get("verificationToken").asText();

        ArgumentCaptor<String> otpCaptorA2 = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendVerificationOtpEmail(eq(emailA), eq("User A"), otpCaptorA2.capture(), eq(5));
        String otpA2 = otpCaptorA2.getValue();

        // 8. OTP cũ mất hiệu lực khi phát hành OTP mới (nếu khác mã)
        if (!otpA1.equals(otpA2)) {
            mockMvc.perform(post("/api/auth/verify-email-otp")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "verificationToken", refreshedTokenA,
                                    "otp", otpA1))))
                    .andExpect(status().isBadRequest());
        }

        // OTP mới xác thực thành công cho A; B vẫn chưa xác thực độc lập
        mockMvc.perform(post("/api/auth/verify-email-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", refreshedTokenA,
                                "otp", otpA2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.emailVerified").value(true));

        assertTrue(userRepository.findByEmail(emailA).orElseThrow().isEmailVerified());
        assertFalse(userRepository.findByEmail(emailB).orElseThrow().isEmailVerified());

        // Tài khoản cũ (emailVerified = true mặc định) vẫn đăng nhập bình thường
        String legacyEmail = uniqueEmail("legacy");
        userRepository.save(new User("usr_legacy_01", "Legacy User", legacyEmail, passwordService.hash("Password@123"), "0909000111", "USER"));
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", legacyEmail, "password", "Password@123"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty());
    }
}
