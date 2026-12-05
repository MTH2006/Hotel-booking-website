
package com.hotelbooking.service;

import com.hotelbooking.model.Booking;
import org.springframework.stereotype.Service;

import java.util.Objects;

@Service
public class BookingChangeNotificationService {

    // FR-93: Tao thong bao huy don dat phong
    public String buildCancellationNotification(Booking booking) {

        validateBooking(booking);

        if (!"CANCELLED".equals(booking.getStatus())) {
            throw new IllegalArgumentException(
                    "Don dat phong chua duoc huy."
            );
        }

        return "Don dat phong da duoc huy!\n"
                + "Ma dat phong: " + booking.getBookingId() + "\n"
                + "Khach hang: " + booking.getGuestName() + "\n"
                + "Khach san: " + booking.getHotelName() + "\n"
                + "Trang thai: CANCELLED";
    }

    // FR-93: Kiem tra co thay doi hay khong
    public boolean hasBookingChanges(
            Booking before, Booking after) {

        validateBookingPair(before, after);

        return !buildChangeDetails(before, after).isEmpty();
    }

    // FR-93: Tao noi dung thong bao thay doi dat phong
    public String buildBookingUpdateNotification(
            Booking before, Booking after) {

        validateBookingPair(before, after);

        String details = buildChangeDetails(before, after);

        if (details.isEmpty()) {
            throw new IllegalArgumentException(
                    "Thong tin dat phong khong co thay doi."
            );
        }

        return "Thong tin dat phong da thay doi!\n"
                + "Ma dat phong: "
                + after.getBookingId() + "\n"
                + details;
    }

    // FR-93: So sanh cac truong du lieu
    private String buildChangeDetails(
            Booking before, Booking after) {

        StringBuilder message = new StringBuilder();

        appendChange(message, "Ngay nhan phong",
                before.getCheckIn(),
                after.getCheckIn(), "");

        appendChange(message, "Ngay tra phong",
                before.getCheckOut(),
                after.getCheckOut(), "");

        appendChange(message, "Loai phong",
                before.getRoomType(),
                after.getRoomType(), "");

        appendChange(message, "Trang thai",
                before.getStatus(),
                after.getStatus(), "");

        appendChange(message, "Tong tien",
                before.getTotalPrice(),
                after.getTotalPrice(), " VND");

        appendChange(message, "So luong phong",
                before.getRoomCount(),
                after.getRoomCount(), "");

        appendChange(message, "Phi dich vu",
                before.getAddonsFee(),
                after.getAddonsFee(), " VND");

        appendChange(message, "Ma khuyen mai",
                before.getPromotionCode(),
                after.getPromotionCode(), "");

        appendChange(message, "So tien giam gia",
                before.getDiscountAmount(),
                after.getDiscountAmount(), " VND");

        if (!Objects.equals(
                before.getAddonsJson(),
                after.getAddonsJson())) {

            message.append(
                    "Dich vu bo sung da thay doi.\n"
            );
        }

        if (!Objects.equals(
                before.getSpecialRequests(),
                after.getSpecialRequests())) {

            message.append(
                    "Ghi chu dat phong da thay doi.\n"
            );
        }

        return message.toString();
    }

    // Ham dung chung, tranh lap code
    private void appendChange(
            StringBuilder message,
            String label,
            Object before,
            Object after,
            String suffix) {

        if (!Objects.equals(before, after)) {

            message.append(label)
                    .append(": ")
                    .append(before == null ? "-" : before)
                    .append(" -> ")
                    .append(after == null ? "-" : after)
                    .append(suffix)
                    .append("\n");
        }
    }

    // Kiem tra hai phien ban cua cung mot don
    private void validateBookingPair(
            Booking before, Booking after) {

        validateBooking(before);
        validateBooking(after);

        if (!before.getBookingId().equals(
                after.getBookingId())) {

            throw new IllegalArgumentException(
                    "Hai don dat phong khong trung khop."
            );
        }
    }

    // Kiem tra thong tin dat phong
    private void validateBooking(Booking booking) {

        if (booking == null
                || booking.getBookingId() == null
                || booking.getBookingId().isBlank()) {

            throw new IllegalArgumentException(
                    "Thong tin dat phong khong hop le."
            );
        }
    }
}
