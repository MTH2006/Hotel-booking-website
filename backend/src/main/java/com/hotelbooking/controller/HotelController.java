package com.hotelbooking.controller;

import com.hotelbooking.model.Hotel;
import com.hotelbooking.service.HotelService;
import com.hotelbooking.service.AuthSessionService;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/hotels")
@CrossOrigin(origins = "*")
public class HotelController {

    private final HotelService hotelService;
    private final AuthSessionService sessions;

    public HotelController(HotelService hotelService, AuthSessionService sessions) {
        this.hotelService = hotelService;
        this.sessions = sessions;
    }

    @GetMapping("/featured")
    public ResponseEntity<List<Hotel>> getFeaturedHotels() {
        return ResponseEntity.ok(hotelService.getFeaturedHotels());
    }

    @GetMapping
    public ResponseEntity<List<Hotel>> getAllHotelsForManagement(@RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!sessions.isAdmin(authorization)) return authorization == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).build() : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        return ResponseEntity.ok(hotelService.getAllHotels());
    }

    // FR-10, FR-11, FR-12: Tìm kiếm, lọc theo giá/sao/tiện nghi/đánh giá và sắp xếp
    @GetMapping("/search")
    public ResponseEntity<List<Hotel>> searchHotels(
            @RequestParam(value = "q", required = false) String query,
            @RequestParam(value = "minPrice", required = false) Long minPrice,
            @RequestParam(value = "maxPrice", required = false) Long maxPrice,
            @RequestParam(value = "stars", required = false) String starsParam,
            @RequestParam(value = "amenities", required = false) String amenitiesParam,
            @RequestParam(value = "minRating", required = false) Double minRating,
            @RequestParam(value = "sortBy", required = false) String sortBy) {

        boolean hasAdvanced = minPrice != null || maxPrice != null
                || (starsParam != null && !starsParam.isBlank())
                || (amenitiesParam != null && !amenitiesParam.isBlank())
                || minRating != null
                || (sortBy != null && !sortBy.isBlank());
        if (!hasAdvanced) {
            return ResponseEntity.ok(hotelService.searchHotels(query));
        }

        List<Integer> stars = (starsParam != null && !starsParam.isBlank())
                ? Arrays.stream(starsParam.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(Integer::valueOf)
                    .toList()
                : List.of();
        List<String> amenities = (amenitiesParam != null && !amenitiesParam.isBlank())
                ? Arrays.stream(amenitiesParam.split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList()
                : List.of();

        return ResponseEntity.ok(hotelService.searchHotels(query, minPrice, maxPrice, stars, amenities, minRating, sortBy));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Hotel> getHotelById(@PathVariable Long id) {
        Hotel hotel = hotelService.getHotelById(id);
        if (hotel == null || Boolean.FALSE.equals(hotel.getActive())) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(hotel);
    }

    // FR-56: Thêm khách sạn mới (Admin)
    @PostMapping
    public ResponseEntity<?> createHotel(@RequestBody Hotel hotel, @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!sessions.isAdmin(authorization)) return authorization == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).build() : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        hotel.setId(null);
        return ResponseEntity.status(HttpStatus.CREATED).body(hotelService.saveHotel(hotel));
    }

    // FR-57..FR-62: Cập nhật thông tin, ảnh, tiện nghi, sao, chính sách, ẩn/hiện khách sạn
    @PutMapping("/{id}")
    public ResponseEntity<?> updateHotel(@PathVariable Long id, @RequestBody Hotel changes, @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!sessions.isAdmin(authorization)) return authorization == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).build() : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        Hotel hotel = hotelService.getHotelById(id);
        if (hotel == null) return ResponseEntity.notFound().build();

        if (changes.getName() != null) hotel.setName(changes.getName());
        if (changes.getLocation() != null) hotel.setLocation(changes.getLocation());
        if (changes.getCity() != null) hotel.setCity(changes.getCity());
        if (changes.getPrice() != null) hotel.setPrice(changes.getPrice());
        if (changes.getOriginalPrice() != null) hotel.setOriginalPrice(changes.getOriginalPrice());
        if (changes.getDescription() != null) hotel.setDescription(changes.getDescription());
        if (changes.getImage() != null) hotel.setImage(changes.getImage());
        if (changes.getAddress() != null) hotel.setAddress(changes.getAddress());
        if (changes.getPhone() != null) hotel.setPhone(changes.getPhone());
        if (changes.getEmail() != null) hotel.setEmail(changes.getEmail());
        if (changes.getImages() != null) hotel.setImages(changes.getImages());
        if (changes.getAmenities() != null) hotel.setAmenities(changes.getAmenities());
        if (changes.getStars() != null) hotel.setStars(changes.getStars());
        if (changes.getVerified() != null) hotel.setVerified(changes.getVerified());
        if (changes.getCheckin() != null) hotel.setCheckin(changes.getCheckin());
        if (changes.getCheckout() != null) hotel.setCheckout(changes.getCheckout());
        if (changes.getCancellationPolicy() != null) hotel.setCancellationPolicy(changes.getCancellationPolicy());
        if (changes.getStayPolicy() != null) hotel.setStayPolicy(changes.getStayPolicy());
        if (changes.getActive() != null) hotel.setActive(changes.getActive());
        return ResponseEntity.ok(hotelService.saveHotel(hotel));
    }

    // FR-62: Ẩn hoặc xóa khách sạn (ưu tiên ẩn nếu đã có đơn đặt phòng liên kết)
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteHotel(@PathVariable Long id, @RequestHeader(value = "Authorization", required = false) String authorization) {
        if (!sessions.isAdmin(authorization)) return authorization == null ? ResponseEntity.status(HttpStatus.UNAUTHORIZED).build() : ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        Hotel hotel = hotelService.getHotelById(id);
        if (hotel == null) return ResponseEntity.notFound().build();
        try {
            hotelService.deleteHotel(id);
            return ResponseEntity.noContent().build();
        } catch (Exception ex) {
            hotel.setActive(false);
            hotelService.saveHotel(hotel);
            return ResponseEntity.ok(Map.of("success", true, "softHidden", true, "message", "Khách sạn đã có dữ liệu liên kết nên được chuyển sang trạng thái ngừng kinh doanh."));
        }
    }
}
