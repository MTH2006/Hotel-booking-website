package com.hotelbooking.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.Booking;
import com.hotelbooking.model.Hotel;
import com.hotelbooking.model.User;
import com.hotelbooking.repository.BookingRepository;
import com.hotelbooking.repository.HotelRepository;
import com.hotelbooking.repository.ReviewRepository;
import com.hotelbooking.repository.UserRepository;
import com.hotelbooking.security.AuthTokenService;
import com.hotelbooking.security.PasswordService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LuxuryReviewsIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private UserRepository userRepository;
    @Autowired private HotelRepository hotelRepository;
    @Autowired private BookingRepository bookingRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private PasswordService passwordService;
    @Autowired private AuthTokenService tokenService;

    private User guestA;
    private User guestB;
    private User admin;
    private Hotel hotel;
    private String tokenA;
    private String tokenB;
    private String tokenAdmin;

    private final List<Long> createdReviewIds = new ArrayList<>();
    private final List<Long> createdBookingIds = new ArrayList<>();
    private final List<Long> createdHotelIds = new ArrayList<>();
    private final List<Long> createdUserIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        String suffix = String.valueOf(System.nanoTime());
        guestA = userRepository.save(new User("usr_lux_a_" + suffix, "Nguyen Minh Anh", "luxa_" + suffix + "@test.vn", passwordService.hash("Password@123"), "0905111001", "USER"));
        guestB = userRepository.save(new User("usr_lux_b_" + suffix, "Tran Hoang Nam", "luxb_" + suffix + "@test.vn", passwordService.hash("Password@123"), "0905111002", "USER"));
        admin = userRepository.save(new User("usr_lux_adm_" + suffix, "Admin Hestora", "luxadm_" + suffix + "@test.vn", passwordService.hash("Password@123"), "0905111999", "ADMIN"));
        createdUserIds.addAll(List.of(guestA.getId(), guestB.getId(), admin.getId()));

        tokenA = "Bearer " + tokenService.issue(guestA);
        tokenB = "Bearer " + tokenService.issue(guestB);
        tokenAdmin = "Bearer " + tokenService.issue(admin);

        hotel = hotelRepository.save(new Hotel(null, "Grand Vista Hotel " + suffix, "Luxury", "featured", 0.0, 0, "Nha Trang", "Khanh Hoa", 3200000L, null, "resort.jpg", "Khu nghi duong ven bien"));
        createdHotelIds.add(hotel.getId());
    }

    @AfterEach
    void tearDown() {
        createdReviewIds.forEach(id -> reviewRepository.findById(id).ifPresent(reviewRepository::delete));
        createdBookingIds.forEach(id -> bookingRepository.findById(id).ifPresent(bookingRepository::delete));
        createdHotelIds.forEach(id -> hotelRepository.findById(id).ifPresent(hotelRepository::delete));
        createdUserIds.forEach(id -> userRepository.findById(id).ifPresent(userRepository::delete));
    }

    private Booking createBooking(User owner, String code, String roomType, String status, int checkoutDaysAgo) {
        Booking booking = new Booking(
                code,
                hotel.getId(),
                hotel.getName(),
                owner.getName(),
                owner.getPhone(),
                owner.getEmail(),
                LocalDate.now().minusDays(checkoutDaysAgo + 2L),
                LocalDate.now().minusDays(checkoutDaysAgo),
                roomType,
                5600000L
        );
        booking.setUserId(owner.getId());
        booking.setStatus(status);
        Booking saved = bookingRepository.save(booking);
        createdBookingIds.add(saved.getId());
        return saved;
    }

    @Test
    void luxuryReviewFlowStatisticsFilteringCriteriaAndSecurity() throws Exception {
        Booking completedA1 = createBooking(guestA, "HST-2026-8841-" + System.nanoTime(), "Ocean Suite", "COMPLETED", 2);
        Booking completedB1 = createBooking(guestB, "HST-2026-8842-" + System.nanoTime(), "Presidential Villa", "COMPLETED", 1);
        Booking activeBooking = createBooking(guestA, "HST-2026-9999-" + System.nanoTime(), "Deluxe Room", "CONFIRMED", 1);

        // Eligible bookings list should include completed stay but not active stay
        mockMvc.perform(get("/api/reviews/eligible-bookings").header("Authorization", tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(completedA1.getId()))
                .andExpect(jsonPath("$[0].roomType").value("Ocean Suite"));

        // Non-owner cannot review another customer's booking
        mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completedA1.getId(),
                                "rating", 5,
                                "comment", "Khong phai don cua toi"
                        ))))
                .andExpect(status().isBadRequest());

        // Non-completed booking cannot be reviewed
        mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", activeBooking.getId(),
                                "rating", 5,
                                "comment", "Don nay chua check out"
                        ))))
                .andExpect(status().isBadRequest());

        // Create rich review A (5 stars, sub-criteria, title, image)
        MvcResult createA = mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completedA1.getId(),
                                "rating", 5,
                                "title", "Khong gian yen tinh, ho boi vo cuc tuyet dep",
                                "cleanlinessRating", 5,
                                "facilitiesRating", 5,
                                "locationRating", 5,
                                "serviceRating", 4,
                                "staffRating", 5,
                                "comment", "Phong Ocean Suite rat sach se va thoang dang. Doi ngu le tan ho tro nhan phong nhanh chong.",
                                "images", List.of("data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.title").value("Khong gian yen tinh, ho boi vo cuc tuyet dep"))
                .andExpect(jsonPath("$.images", hasSize(1)))
                .andReturn();
        long reviewIdA = objectMapper.readTree(createA.getResponse().getContentAsString()).get("id").asLong();
        createdReviewIds.add(reviewIdA);

        // Eligible bookings should now exclude already-reviewed booking A1
        mockMvc.perform(get("/api/reviews/eligible-bookings").header("Authorization", tokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        // Duplicate booking review must fail
        mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completedA1.getId(),
                                "rating", 4,
                                "comment", "Thu gui lan thu hai cho cung mot don"
                        ))))
                .andExpect(status().isBadRequest());

        // Create second review B (4 stars)
        MvcResult createB = mockMvc.perform(post("/api/reviews")
                        .header("Authorization", tokenB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "bookingId", completedB1.getId(),
                                "rating", 4,
                                "title", "Bua sang phong phu",
                                "cleanlinessRating", 5,
                                "facilitiesRating", 4,
                                "locationRating", 5,
                                "serviceRating", 4,
                                "staffRating", 5,
                                "comment", "Biet thu rong rai, rieng tu va nhan vien than thien."
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        long reviewIdB = objectMapper.readTree(createB.getResponse().getContentAsString()).get("id").asLong();
        createdReviewIds.add(reviewIdB);

        // Moderate both reviews to PUBLISHED
        mockMvc.perform(put("/api/reviews/admin/" + reviewIdA + "/moderation")
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PUBLISHED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        mockMvc.perform(put("/api/reviews/admin/" + reviewIdB + "/moderation")
                        .header("Authorization", tokenAdmin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PUBLISHED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PUBLISHED"));

        // Verify summary aggregates averageRating=(5+4)/2=4.5, criteria cleanliness=(5+5)/2=5.0, facilities=(5+4)/2=4.5
        mockMvc.perform(get("/api/reviews/summary").param("hotelId", String.valueOf(hotel.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalReviews").value(2))
                .andExpect(jsonPath("$.averageRating").value(4.5))
                .andExpect(jsonPath("$.ratingLabel").value("Xuất sắc"))
                .andExpect(jsonPath("$.distribution[0].star").value(5))
                .andExpect(jsonPath("$.distribution[0].percentage").value(50))
                .andExpect(jsonPath("$.distribution[1].star").value(4))
                .andExpect(jsonPath("$.distribution[1].percentage").value(50))
                .andExpect(jsonPath("$.criteria[0].key").value("cleanliness"))
                .andExpect(jsonPath("$.criteria[0].score").value(5.0))
                .andExpect(jsonPath("$.criteria[1].key").value("facilities"))
                .andExpect(jsonPath("$.criteria[1].score").value(4.5));

        // Verify public filtering and sorting
        mockMvc.perform(get("/api/reviews/public")
                        .param("hotelId", String.valueOf(hotel.getId()))
                        .param("rating", "4")
                        .param("sort", "lowest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].authorName").value("Tran Hoang Nam"))
                .andExpect(jsonPath("$.items[0].hotelName").value(hotel.getName()))
                .andExpect(jsonPath("$.items[0].verifiedStay").value(true));

        // Verify legacy endpoint still returns JSON array of List<Review>
        mockMvc.perform(get("/api/reviews").param("hotelId", String.valueOf(hotel.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        // Verify SSE endpoint accepts subscriptions cleanly
        mockMvc.perform(get("/api/reviews/stream").accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isOk());
    }
}
