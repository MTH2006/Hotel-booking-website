package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.Promotion;
import com.hotelbooking.model.Room;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.*;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import com.hotelbooking.service.EmailService;
import org.junit.jupiter.api.BeforeEach;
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

import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * E2E API Integration Journeys covering Booking -> Promo -> Payment -> Voucher -> Notifications -> Support -> FAQ -> Logout.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class Batch4EndToEndFlowsIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private PromotionRepository promotionRepository;
    @Autowired private SupportRequestRepository supportRequestRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;
    @SpyBean private EmailService emailService;

    private User customer;
    private User staff;
    private User admin;
    private Hotel hotel;
    private Room room;
    private String tokenCustomer;
    private String tokenStaff;
    private String tokenAdmin;

    @BeforeEach
    void setUp() {
        customer = userRepository.save(new User("usr_e2e_c", "E2E Customer", "e2e_c@test.vn", passwordService.hash("Password@123"), "0907000111", "USER"));
        staff = userRepository.save(new User("usr_e2e_s", "E2E Staff", "e2e_s@test.vn", passwordService.hash("Password@123"), "0907000222", "STAFF"));
        admin = userRepository.save(new User("usr_e2e_a", "E2E Admin", "e2e_a@test.vn", passwordService.hash("Password@123"), "0907000333", "ADMIN"));

        tokenCustomer = "Bearer " + tokenService.issue(customer);
        tokenStaff = "Bearer " + tokenService.issue(staff);
        tokenAdmin = "Bearer " + tokenService.issue(admin);

        hotel = new Hotel(null, "E2E Serenity Resort", "Luxury", "featured", 4.9, 50, "Phu Quoc", "Phú Quốc", 3000000L, null, "e2e.jpg", "Resort 5 sao");
        hotel.setStars(5);
        hotel.setAmenities("Pool,Spa,Wifi");
        hotel = hotelRepository.save(hotel);

        room = new Room(null, hotel.getId(), "Ocean Villa", 3000000L, 4, 3, "Biet thu bien");
        room = roomRepository.save(room);

        Promotion promo = new Promotion();
        promo.setCode("E2E10OFF");
        promo.setTitle("Giam 10% E2E");
        promo.setDiscountPercent(10.0);
        promo.setMaxDiscountAmount(1000000L);
        promo.setMinBookingAmount(1000000L);
        promo.setUsageLimit(50);
        promo.setUsedCount(0);
        promo.setStartDate(LocalDate.now().minusDays(1));
        promo.setEndDate(LocalDate.now().plusDays(30));
        promo.setIsActive(true);
        promotionRepository.save(promo);
    }

    @Test
    void e2eCustomerBookingPromoPaymentVoucherAndNotificationsFlow() throws Exception {
        LocalDate ci = LocalDate.now().plusDays(15);
        LocalDate co = LocalDate.now().plusDays(17); // 2 nights * 3,000,000 = 6,000,000; 10% = 600,000 -> 5,400,000

        // 1. Validate promo
        mockMvc.perform(post("/api/promotions/apply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"E2E10OFF\",\"bookingAmount\":6000000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.discountAmount").value(600000));

        // 2. Create booking with Idempotency-Key (FR-TECH-10)
        String idemKey = "e2e-book-" + System.nanoTime();
        MvcResult bookRes = mockMvc.perform(post("/api/bookings")
                        .header("Authorization", tokenCustomer)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.ofEntries(
                                Map.entry("hotelId", hotel.getId()),
                                Map.entry("roomId", room.getId()),
                                Map.entry("roomType", "Ocean Villa"),
                                Map.entry("roomCount", 1),
                                Map.entry("checkIn", ci.toString()),
                                Map.entry("checkOut", co.toString()),
                                Map.entry("adults", 2),
                                Map.entry("children", 0),
                                Map.entry("promotionCode", "E2E10OFF"),
                                Map.entry("paymentMethod", "VNPAY"),
                                Map.entry("guestName", "E2E Customer"),
                                Map.entry("guestEmail", "e2e_c@test.vn"),
                                Map.entry("guestPhone", "0907000111")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.booking.totalPrice").value(5400000))
                .andReturn();
        String bookingId = objectMapper.readTree(bookRes.getResponse().getContentAsString())
                .get("booking").get("bookingId").asText();

        // 3. Request PAYMENT OTP & process online payment (FR-39)
        String payIdemKey = "e2e-pay-" + System.nanoTime();
        MvcResult payOtpReq = mockMvc.perform(post("/api/payments/request-otp")
                        .header("Authorization", tokenCustomer)
                        .header("Idempotency-Key", payIdemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", bookingId,
                                "paymentMethod", "VNPAY",
                                "amount", 5400000L,
                                "cardOrBankInfo", "9704198526191432"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purpose").value("PAYMENT"))
                .andReturn();
        String payVerToken = objectMapper.readTree(payOtpReq.getResponse().getContentAsString()).get("verificationToken").asText();

        ArgumentCaptor<String> payOtpCaptor = ArgumentCaptor.forClass(String.class);
        verify(emailService, atLeastOnce()).sendPurposeOtpEmail(eq("e2e_c@test.vn"), eq("E2E Customer"), payOtpCaptor.capture(), eq(5), eq("PAYMENT"), anyString());
        String payOtp = payOtpCaptor.getValue();

        MvcResult payOtpVerify = mockMvc.perform(post("/api/auth/verify-email-otp")
                        .header("Authorization", tokenCustomer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "verificationToken", payVerToken,
                                "otp", payOtp))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.otpGrantToken").isNotEmpty())
                .andReturn();
        String otpGrantToken = objectMapper.readTree(payOtpVerify.getResponse().getContentAsString()).get("otpGrantToken").asText();

        MvcResult payRes = mockMvc.perform(post("/api/payments/process")
                        .header("Authorization", tokenCustomer)
                        .header("Idempotency-Key", payIdemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", bookingId,
                                "paymentMethod", "VNPAY",
                                "amount", 5400000L,
                                "cardOrBankInfo", "9704198526191432",
                                "otpGrantToken", otpGrantToken))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.payment.status").value("SUCCESS"))
                .andReturn();
        String txnId = objectMapper.readTree(payRes.getResponse().getContentAsString())
                .get("payment").get("transactionId").asText();

        // 4. View voucher & receipt (FR-37, FR-44)
        mockMvc.perform(get("/api/bookings/{id}/voucher", bookingId)
                        .header("Authorization", tokenCustomer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.totalPrice").value(5400000));

        mockMvc.perform(get("/api/payments/receipt/{txnId}", txnId)
                        .header("Authorization", tokenCustomer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value(txnId));

        // 5. Verify DB Notifications created (FR-91 & FR-92) and mark first read
        MvcResult notifRes = mockMvc.perform(get("/api/notifications/my")
                        .header("Authorization", tokenCustomer))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode notifs = objectMapper.readTree(notifRes.getResponse().getContentAsString());
        assertTrue(notifs.size() >= 2, "Should persist booking and payment notifications");
        long firstNotifId = notifs.get(0).get("id").asLong();

        mockMvc.perform(put("/api/notifications/{id}/read", firstNotifId)
                        .header("Authorization", tokenCustomer))
                .andExpect(status().isOk());
    }

    @Test
    void e2eSupportTicketAndFaqManagementFlow() throws Exception {
        // 1. Customer submits support request (FR-94)
        MvcResult supRes = mockMvc.perform(post("/api/support/requests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "customerName", "E2E Customer",
                                "customerEmail", "e2e_c@test.vn",
                                "subject", "Hoi hoa don VAT",
                                "message", "Toi can xuat hoa don VAT cho don dat phong."))))
                .andExpect(status().isCreated())
                .andReturn();
        long reqId = objectMapper.readTree(supRes.getResponse().getContentAsString()).get("requestId").asLong();

        // 2. Staff accepts and resolves support request (FR-95)
        mockMvc.perform(put("/api/support/requests/{id}/accept", reqId)
                        .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        mockMvc.perform(put("/api/support/requests/{id}/resolve", reqId)
                        .header("Authorization", tokenStaff)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"responseMessage\":\"Da xuat hoa don dien tu qua email.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        // 3. Admin creates FAQ & Public lists FAQs (FR-96)
        MvcResult faqRes = mockMvc.perform(post("/api/faqs")
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "question", "Co ho tro xuat hoa don VAT khong?",
                                "answer", "Co, HESTORA xuat hoa don VAT dien tu.",
                                "category", "PAYMENT"))))
                .andExpect(status().isCreated())
                .andReturn();
        long faqId = objectMapper.readTree(faqRes.getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(get("/api/faqs"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("hoa don VAT")));

        mockMvc.perform(delete("/api/faqs/{id}", faqId)
                        .header("Authorization", tokenAdmin))
                .andExpect(status().isNoContent());
    }
    
    // FR-94 va FR-95: Kiem tra bao mat va quy trinh xu ly
    @Test
    void shouldProtectSupportRequestLifecycle() throws Exception {

        // 1. Khach hang gui du lieu trai phep
        MvcResult created = mockMvc.perform(
                post("/api/support/requests")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "id", 999L,
                        "customerName", "E2E Customer",
                        "customerEmail", "e2e_c@test.vn",
                        "subject", "Ho tro dat phong",
                        "message", "Toi can ho tro.",
                        "status", "RESOLVED",
                        "responseMessage", "Fake response",
                        "resolvedAt", "2026-01-01T10:00:00"
                ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        long requestId = objectMapper.readTree(
                created.getResponse().getContentAsString()
        ).get("requestId").asLong();

        var saved = supportRequestRepository
                .findById(requestId).orElseThrow();

        assertEquals("PENDING", saved.getStatus());
        assertNull(saved.getResponseMessage());
        assertNull(saved.getResolvedAt());

        // 2. Khach hang khong co quyen tiep nhan
        mockMvc.perform(
                put("/api/support/requests/{id}/accept", requestId)
                .header("Authorization", tokenCustomer))
                .andExpect(status().isForbidden());

        // 3. Khong duoc dong yeu cau chua tiep nhan
        mockMvc.perform(
                put("/api/support/requests/{id}/resolve", requestId)
                .header("Authorization", tokenStaff)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"responseMessage\":\"Da xu ly\"}"))
                .andExpect(status().isConflict());

        // 4. Nhan vien tiep nhan yeu cau
        mockMvc.perform(
                put("/api/support/requests/{id}/accept", requestId)
                .header("Authorization", tokenStaff))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));

        // 5. Khong duoc tiep nhan lan thu hai
        mockMvc.perform(
                put("/api/support/requests/{id}/accept", requestId)
                .header("Authorization", tokenStaff))
                .andExpect(status().isConflict());

        // 6. Tu choi phan hoi trong
        mockMvc.perform(
                put("/api/support/requests/{id}/resolve", requestId)
                .header("Authorization", tokenStaff)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"responseMessage\":\"   \"}"))
                .andExpect(status().isBadRequest());

        // 7. Giai quyet yeu cau thanh cong
        mockMvc.perform(
                put("/api/support/requests/{id}/resolve", requestId)
                .header("Authorization", tokenStaff)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"responseMessage\":\"Da ho tro khach hang\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"));

        // 8. Khong duoc ghi de phan hoi da luu
        mockMvc.perform(
                put("/api/support/requests/{id}/resolve", requestId)
                .header("Authorization", tokenStaff)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"responseMessage\":\"Phan hoi moi\"}"))
                .andExpect(status().isConflict());

        // 9. Kiem tra du lieu cuoi cung trong database
        var resolved = supportRequestRepository
                .findById(requestId).orElseThrow();

        assertEquals("RESOLVED", resolved.getStatus());

        assertEquals(
                "Da ho tro khach hang",
                resolved.getResponseMessage()
        );

        assertNotNull(resolved.getResolvedAt());
    }
        // FR-84: Kiem tra quyen truy cap API ADMIN
    @Test
    void shouldEnforceAdminAccessControl() throws Exception {

        mockMvc.perform(get("/api/admin/users"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenCustomer))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenStaff))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenAdmin))
                .andExpect(status().isOk());
    }

    // FR-82, FR-84: Chan token cua tai khoan bi khoa
    @Test
    void shouldRejectTokenOfLockedAccount() throws Exception {

        mockMvc.perform(get("/api/support/requests")
                .header("Authorization", tokenStaff))
                .andExpect(status().isOk());

        mockMvc.perform(
                put("/api/admin/users/{id}/status", staff.getId())
                .param("active", "false")
                .header("Authorization", tokenAdmin))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/support/requests")
                .header("Authorization", tokenStaff))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(
                put("/api/admin/users/{id}/status", staff.getId())
                .param("active", "true")
                .header("Authorization", tokenAdmin))
                .andExpect(status().isOk());

        User unlocked = userRepository
                .findById(staff.getId()).orElseThrow();

        assertTrue(unlocked.isActive());

        String newToken = "Bearer " + tokenService.issue(unlocked);

        mockMvc.perform(get("/api/support/requests")
                .header("Authorization", newToken))
                .andExpect(status().isOk());
    }

    // FR-83, FR-84: Ap dung quyen moi ngay sau khi thay doi
    @Test
    void shouldApplyUpdatedRoleImmediately() throws Exception {

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenStaff))
                .andExpect(status().isForbidden());

        mockMvc.perform(
                put("/api/admin/users/{id}/role", staff.getId())
                .header("Authorization", tokenAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenStaff))
                .andExpect(status().isOk());

        mockMvc.perform(
                put("/api/admin/users/{id}/role", staff.getId())
                .header("Authorization", tokenAdmin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"STAFF\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/admin/users")
                .header("Authorization", tokenStaff))
                .andExpect(status().isForbidden());
    }
}
