
package com.hotelbooking.service;

import com.hotelbooking.model.SupportRequest;
import com.hotelbooking.repository.SupportRequestRepository;
import com.hotelbooking.model.CustomerNotification;
import com.hotelbooking.repository.CustomerNotificationRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Sort;

import java.util.Map;
import java.util.List;
import java.time.LocalDateTime;
import java.util.regex.Pattern;

@Service
public class SupportRequestService {

    private final SupportRequestRepository supportRequestRepository;

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final CustomerNotificationRepository notificationRepository;
    private final CustomerNotificationRealtimeService realtimeService;

    public SupportRequestService(
        SupportRequestRepository supportRequestRepository) {
            this(supportRequestRepository, null, null);
}

@Autowired
public SupportRequestService(
        SupportRequestRepository supportRequestRepository,
        CustomerNotificationRepository notificationRepository,
        CustomerNotificationRealtimeService realtimeService) {

    this.supportRequestRepository = supportRequestRepository;
    this.notificationRepository = notificationRepository;
    this.realtimeService = realtimeService;
}

    // FR-94: Tiep nhan yeu cau ho tro cua khach hang
    @Transactional
public SupportRequest createSupportRequest(SupportRequest request) {
    return createSupportRequest(request, null);
}

@Transactional
public SupportRequest createSupportRequest(
        SupportRequest request, Long customerUserId) {

        if (request == null) {
            throw new IllegalArgumentException(
                    "Thong tin yeu cau ho tro khong hop le.");
        }

        String customerName =
                normalize(request.getCustomerName());

        String customerEmail =
                normalize(request.getCustomerEmail());

        String subject = normalize(request.getSubject());

        String message = normalize(request.getMessage());

        // Kiem tra ten khach hang
        if (customerName.isBlank() || customerName.length() > 150) {
            throw new IllegalArgumentException(
                    "Ten khach hang khong hop le.");
        }

        // Kiem tra email lien he
        if (customerEmail.length() > 255
                || !EMAIL_PATTERN.matcher(customerEmail).matches()) {
            throw new IllegalArgumentException(
                    "Email lien he khong hop le.");
        }

        // Kiem tra chu de
        if (subject.isBlank() || subject.length() > 200) {
            throw new IllegalArgumentException(
                    "Chu de ho tro khong hop le.");
        }

        // Kiem tra noi dung yeu cau
        if (message.isBlank() || message.length() > 5000) {
            throw new IllegalArgumentException(
                    "Noi dung ho tro khong hop le.");
        }

        
        // FR-94: Tao entity moi de ngan mass assignment
        SupportRequest newRequest = new SupportRequest();

        newRequest.setCustomerName(customerName);
        newRequest.setCustomerUserId(customerUserId);
        newRequest.setCustomerEmail(customerEmail);
        newRequest.setSubject(subject);
        newRequest.setMessage(message);

        // Du lieu do he thong quan ly
        newRequest.setId(null);
        newRequest.setStatus("PENDING");
        newRequest.setCreatedAt(LocalDateTime.now());

        // Khach hang khong duoc tu gan phan hoi
        newRequest.setResponseMessage(null);
        newRequest.setResolvedAt(null);

        return supportRequestRepository.save(newRequest);

    }

    // Loai bo khoang trang thua va xu ly gia tri null
    private String normalize(String value) {
        return value == null ? "" : value.trim();
    }

    // FR-95: Lay danh sach yeu cau ho tro moi nhat
    @Transactional(readOnly = true)
    public List<SupportRequest> getAllSupportRequests() {

        return supportRequestRepository.findAll(
                Sort.by(Sort.Direction.DESC, "createdAt")
        );
    }

    // FR-95: Nhan vien tiep nhan yeu cau ho tro
    @Transactional
    public SupportRequest acceptSupportRequest(Long requestId) {

        // Kiem tra ma yeu cau
        if (requestId == null || requestId <= 0) {
            throw new IllegalArgumentException(
                    "Ma yeu cau ho tro khong hop le.");
        }

        // FR-95: Cap nhat co dieu kien de tranh tiep nhan trung
        int updated = supportRequestRepository
                .acceptIfPending(requestId);

        // Chi mot nhan vien co the tiep nhan thanh cong
        if (updated == 1) {

            // Lay lai yeu cau sau khi cap nhat PostgreSQL
            return supportRequestRepository.findById(requestId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Khong the tai lai yeu cau da tiep nhan."));
        }

        // Kiem tra yeu cau co ton tai hay khong
        if (supportRequestRepository.findById(requestId).isEmpty()) {
            throw new IllegalArgumentException(
                    "Khong tim thay yeu cau ho tro.");
        }

        // Yeu cau khong con trang thai PENDING
        throw new IllegalStateException(
                "Yeu cau khong o trang thai cho xu ly.");
    }
    private void notifyCustomerSupportResolved(SupportRequest request) {

    if (request.getCustomerUserId() == null) {
        return;
    }

    CustomerNotification notification = new CustomerNotification();

    notification.setBookingId("SUPPORT-" + request.getId());
    notification.setUserId(request.getCustomerUserId());
    notification.setRecipientEmail(request.getCustomerEmail());
    notification.setType("SUPPORT_RESOLVED");

   notification.setTitle(
        "Yêu cầu hỗ trợ #" + request.getId()
                + "đã được giải quyết"
);

notification.setMessage(
        "Chủ đề: " + request.getSubject() + "\n\n"
        + "Phản hồi từ nhân viên HESTORA:\n"
        + request.getResponseMessage()
);

    notification.setRead(false);

    CustomerNotification saved =
            notificationRepository.save(notification);

    if (TransactionSynchronizationManager.isSynchronizationActive()) {
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        realtimeService.pushToUser(
                                request.getCustomerUserId(),
                                Map.of("title", saved.getTitle())
                        );
                    }
                }
        );
    }
}
    @Transactional
    public SupportRequest resolveSupportRequest(
            Long requestId, String responseMessage) {

        if (requestId == null || requestId <= 0) {
            throw new IllegalArgumentException(
                    "Mã yêu cầu hỗ trợ không hợp lệ."
            );
        }

        String response = normalize(responseMessage);

        if (response.isBlank() || response.length() > 5000) {
            throw new IllegalArgumentException(
                    "Nội dung phản hồi phải có từ 1 - 5000 ký tự."
            );
        }

        // Chi giai quyet yeu cau dang IN_PROGRESS
        int updated = supportRequestRepository
                .resolveIfInProgress(
                        requestId,
                        response,
                        LocalDateTime.now()
                );

       if (updated == 1) {

    SupportRequest resolved = supportRequestRepository
            .findById(requestId)
            .orElseThrow(() ->
                    new IllegalStateException(
                            "Không thể tải lại yêu cầu hỗ trợ."
                    ));

    notifyCustomerSupportResolved(resolved);

    return resolved;
}

        if (supportRequestRepository
                .findById(requestId).isEmpty()) {

            throw new IllegalArgumentException(
                    "Không tìm thấy yêu cầu hỗ trợ."
            );
        }

        throw new IllegalStateException(
                "Chỉ được giải quyết yêu cầu đang được xử lý."
        );
    }
}

  