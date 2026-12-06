package com.hotelbooking.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Entity
@Table(name = "reviews")
public class Review {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "hotel_id", nullable = false)
    private Long hotelId;

    @Column(name = "booking_id", nullable = false, unique = true)
    private Long bookingId;

    @Column(name = "user_uuid", nullable = false, length = 64)
    private String userUuid;

    @Column(name = "author_name", nullable = false, length = 150)
    private String authorName;

    @Column(length = 180)
    private String title;

    @Column(nullable = false)
    private Integer rating;

    @Column(name = "cleanliness_rating")
    private Integer cleanlinessRating;

    @Column(name = "facilities_rating")
    private Integer facilitiesRating;

    @Column(name = "location_rating")
    private Integer locationRating;

    @Column(name = "service_rating")
    private Integer serviceRating;

    @Column(name = "staff_rating")
    private Integer staffRating;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String comment;

    @JsonIgnore
    @Column(name = "images_json", columnDefinition = "TEXT")
    private String imagesJson;

    @Column(nullable = false, length = 20)
    private String status = "PENDING";

    @Column(name = "staff_reply", columnDefinition = "TEXT")
    private String staffReply;

    @JsonIgnore
    @Column(name = "staff_replier_id")
    private Long staffReplierId;

    @Column(name = "staff_replier_name", length = 150)
    private String staffReplierName;

    @Column(name = "staff_replied_at")
    private LocalDateTime staffRepliedAt;

    @Column(name = "staff_reply_updated_at")
    private LocalDateTime staffReplyUpdatedAt;

    @Column(name = "staff_read", nullable = false)
    private boolean staffRead = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    @Transient
    private String hotelName;

    @Transient
    private String bookingCode;

    @Transient
    private String roomType;

    @Transient
    private boolean verifiedStay = true;

    @Transient
    private Boolean unreadForStaff;

    @Transient
    private List<String> images = Collections.emptyList();

    public Long getId() { return id; }
    public Long getHotelId() { return hotelId; }
    public void setHotelId(Long hotelId) { this.hotelId = hotelId; }
    public Long getBookingId() { return bookingId; }
    public void setBookingId(Long bookingId) { this.bookingId = bookingId; }
    @JsonIgnore public String getUserUuid() { return userUuid; }
    public void setUserUuid(String userUuid) { this.userUuid = userUuid; }
    public String getAuthorName() { return authorName; }
    public void setAuthorName(String authorName) { this.authorName = authorName; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Integer getRating() { return rating; }
    public void setRating(Integer rating) { this.rating = rating; }
    public Integer getCleanlinessRating() { return cleanlinessRating; }
    public void setCleanlinessRating(Integer cleanlinessRating) { this.cleanlinessRating = cleanlinessRating; }
    public Integer getFacilitiesRating() { return facilitiesRating; }
    public void setFacilitiesRating(Integer facilitiesRating) { this.facilitiesRating = facilitiesRating; }
    public Integer getLocationRating() { return locationRating; }
    public void setLocationRating(Integer locationRating) { this.locationRating = locationRating; }
    public Integer getServiceRating() { return serviceRating; }
    public void setServiceRating(Integer serviceRating) { this.serviceRating = serviceRating; }
    public Integer getStaffRating() { return staffRating; }
    public void setStaffRating(Integer staffRating) { this.staffRating = staffRating; }
    public String getComment() { return comment; }
    public void setComment(String comment) { this.comment = comment; }
    @JsonIgnore public String getImagesJson() { return imagesJson; }
    public void setImagesJson(String imagesJson) { this.imagesJson = imagesJson; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getStaffReply() { return staffReply; }
    public void setStaffReply(String staffReply) { this.staffReply = staffReply; }
    @JsonIgnore public Long getStaffReplierId() { return staffReplierId; }
    public void setStaffReplierId(Long staffReplierId) { this.staffReplierId = staffReplierId; }
    public String getStaffReplierName() { return staffReplierName; }
    public void setStaffReplierName(String staffReplierName) { this.staffReplierName = staffReplierName; }
    public LocalDateTime getStaffRepliedAt() { return staffRepliedAt; }
    public void setStaffRepliedAt(LocalDateTime staffRepliedAt) { this.staffRepliedAt = staffRepliedAt; }
    public LocalDateTime getStaffReplyUpdatedAt() { return staffReplyUpdatedAt; }
    public void setStaffReplyUpdatedAt(LocalDateTime staffReplyUpdatedAt) { this.staffReplyUpdatedAt = staffReplyUpdatedAt; }
    public boolean isStaffRead() { return staffRead; }
    public void setStaffRead(boolean staffRead) { this.staffRead = staffRead; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }

    public String getHotelName() { return hotelName; }
    public void setHotelName(String hotelName) { this.hotelName = hotelName; }
    public String getBookingCode() { return bookingCode; }
    public void setBookingCode(String bookingCode) { this.bookingCode = bookingCode; }
    public String getRoomType() { return roomType; }
    public void setRoomType(String roomType) { this.roomType = roomType; }
    public boolean isVerifiedStay() { return verifiedStay; }
    public void setVerifiedStay(boolean verifiedStay) { this.verifiedStay = verifiedStay; }
    public Boolean getUnreadForStaff() { return unreadForStaff; }
    public void setUnreadForStaff(Boolean unreadForStaff) { this.unreadForStaff = unreadForStaff; }
    public List<String> getImages() { return images; }
    public void setImages(List<String> images) { this.images = images != null ? images : Collections.emptyList(); }
}
