package com.hotelbooking.service;

import com.hotelbooking.model.Hotel;
import com.hotelbooking.repository.HotelRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

@Service
public class HotelService {

    private static final Logger log = LoggerFactory.getLogger(HotelService.class);
    private final HotelRepository hotelRepository;

    public HotelService(HotelRepository hotelRepository) {
        this.hotelRepository = hotelRepository;
    }

    @PostConstruct
    @Transactional
    public void initSeedDataIfEmpty() {
        if (hotelRepository.count() == 0) {
            log.info("Hotels table is empty, initializing default hotels into PostgreSQL...");
            hotelRepository.save(new Hotel(
                    null,
                    "Grand Vista Hotel",
                    "Được yêu thích",
                    "featured",
                    4.8,
                    256,
                    "Quận 1, TP. Hồ Chí Minh",
                    "TP. Hồ Chí Minh",
                    1850000L,
                    null,
                    "assets/images/hotel_grand_vista.jpg",
                    "Khách sạn cao cấp giữa lòng Sài Gòn với tầm nhìn toàn cảnh ngoạn mục và dịch vụ 5 sao sang trọng."
            ));

            hotelRepository.save(new Hotel(
                    null,
                    "Sunrise Resort Phú Quốc",
                    "Giảm giá 20%",
                    "discount",
                    4.7,
                    312,
                    "Phú Quốc, Kiên Giang",
                    "Phú Quốc",
                    2500000L,
                    3125000L,
                    "assets/images/hotel_sunrise_resort.jpg",
                    "Resort nghỉ dưỡng bên bãi biển cát trắng tinh khôi Phú Quốc với hồ bơi vô cực và khuôn viên nhiệt đới xanh mát."
            ));

            hotelRepository.save(new Hotel(
                    null,
                    "The Lumiere Hotel",
                    "Phổ biến",
                    "popular",
                    4.6,
                    196,
                    "Đà Nẵng",
                    "Đà Nẵng",
                    1650000L,
                    null,
                    "assets/images/hotel_the_lumiere.jpg",
                    "Toạ lạc ngay bờ sông Hàn và trung tâm thành phố Đà Nẵng, thiết kế hiện đại với Sky Bar và hồ bơi tầng thượng."
            ));

            hotelRepository.save(new Hotel(
                    null,
                    "Melia Vinpearl Nha Trang",
                    "Mới",
                    "new",
                    4.9,
                    420,
                    "Nha Trang, Khánh Hòa",
                    "Nha Trang",
                    2800000L,
                    null,
                    "assets/images/hotel_melia_nha_trang.jpg",
                    "Tổ hợp nghỉ dưỡng chuẩn quốc tế hướng biển Nha Trang với bãi biển riêng và hệ thống ẩm thực thượng hạng."
            ));
            log.info("Default hotels successfully seeded into PostgreSQL.");
        }
    }

    public List<Hotel> getFeaturedHotels() {
        return hotelRepository.findAll().stream().filter(h -> !Boolean.FALSE.equals(h.getActive())).toList();
    }

    public List<Hotel> getAllHotels() {
        return hotelRepository.findAll();
    }

    public List<Hotel> searchHotels(String query) {
        if (query == null || query.trim().isEmpty()) {
            return getFeaturedHotels();
        }
        return hotelRepository.searchHotels(query.trim()).stream().filter(h -> !Boolean.FALSE.equals(h.getActive())).toList();
    }

    // FR-10, FR-11, FR-12: Tìm kiếm, lọc (giá, sao, tiện nghi, đánh giá) & sắp xếp khách sạn
    public List<Hotel> searchHotels(
            String query,
            Long minPrice,
            Long maxPrice,
            List<Integer> stars,
            List<String> amenities,
            Double minRating,
            String sortBy) {

        List<Hotel> base = (query == null || query.trim().isEmpty())
                ? getFeaturedHotels()
                : hotelRepository.searchHotels(query.trim()).stream()
                    .filter(h -> !Boolean.FALSE.equals(h.getActive()))
                    .toList();

        var stream = base.stream()
                .filter(h -> minPrice == null || (h.getPrice() != null && h.getPrice() >= minPrice))
                .filter(h -> maxPrice == null || (h.getPrice() != null && h.getPrice() <= maxPrice))
                .filter(h -> minRating == null || (h.getRating() != null && h.getRating() >= minRating))
                .filter(h -> stars == null || stars.isEmpty() || (h.getStars() != null && stars.contains(h.getStars())))
                .filter(h -> matchesAmenities(h, amenities));

        Comparator<Hotel> comparator = switch (sortBy != null ? sortBy.trim().toLowerCase(Locale.ROOT) : "featured") {
            case "price_asc" -> Comparator.comparing(h -> h.getPrice() != null ? h.getPrice() : Long.MAX_VALUE);
            case "price_desc" -> Comparator.comparing((Hotel h) -> h.getPrice() != null ? h.getPrice() : 0L).reversed();
            case "rating_desc" -> Comparator.comparing((Hotel h) -> h.getRating() != null ? h.getRating() : 0.0).reversed();
            case "popular" -> Comparator.comparing((Hotel h) -> h.getReviewsCount() != null ? h.getReviewsCount() : 0).reversed();
            default -> Comparator.comparing(h -> h.getId() != null ? h.getId() : 0L);
        };

        return stream.sorted(comparator).toList();
    }

    private boolean matchesAmenities(Hotel hotel, List<String> requestedAmenities) {
        if (requestedAmenities == null || requestedAmenities.isEmpty()) {
            return true;
        }
        String haystack = ((hotel.getAmenities() != null ? hotel.getAmenities() : "") + " "
                + (hotel.getDescription() != null ? hotel.getDescription() : "")).toLowerCase(Locale.ROOT);
        for (String token : requestedAmenities) {
            if (token == null || token.isBlank()) continue;
            String t = token.trim().toLowerCase(Locale.ROOT);
            boolean matched = switch (t) {
                case "pool" -> haystack.contains("hồ bơi") || haystack.contains("pool");
                case "beach" -> haystack.contains("bãi biển") || haystack.contains("biển") || haystack.contains("beach");
                case "breakfast" -> haystack.contains("buffet") || haystack.contains("ăn sáng") || haystack.contains("sáng") || haystack.contains("ẩm thực");
                case "spa" -> haystack.contains("spa") || haystack.contains("massage");
                case "wifi" -> haystack.contains("wi-fi") || haystack.contains("wifi") || haystack.contains("cao cấp");
                default -> haystack.contains(t);
            };
            if (!matched) return false;
        }
        return true;
    }

    public Hotel getHotelById(Long id) {
        return hotelRepository.findById(id).orElse(null);
    }

    public Hotel saveHotel(Hotel hotel) {
        if (hotel.getName() == null || hotel.getName().isBlank()) {
            throw new IllegalArgumentException("Tên khách sạn không được để trống.");
        }
        if (hotel.getPrice() == null || hotel.getPrice() < 0) {
            hotel.setPrice(0L);
        }
        if (hotel.getLocation() == null || hotel.getLocation().isBlank()) {
            hotel.setLocation(hotel.getAddress() != null && !hotel.getAddress().isBlank() ? hotel.getAddress() : "Việt Nam");
        }
        if (hotel.getCity() == null || hotel.getCity().isBlank()) {
            hotel.setCity(hotel.getLocation());
        }
        if (hotel.getActive() == null) {
            hotel.setActive(true);
        }
        hotel.setUpdatedAt(java.time.LocalDateTime.now());
        return hotelRepository.save(hotel);
    }

    public void deleteHotel(Long id) {
        hotelRepository.deleteById(id);
    }
}
