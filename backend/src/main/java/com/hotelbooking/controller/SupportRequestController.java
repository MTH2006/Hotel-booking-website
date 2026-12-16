package com.hotelbooking.controller;

import com.hotelbooking.dto.CreateSupportRequest;
import com.hotelbooking.model.SupportRequest;
import com.hotelbooking.model.User;
import com.hotelbooking.security.AccessControlService;
import com.hotelbooking.service.SupportRequestService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/support/requests")
@CrossOrigin(origins = "*")
public class SupportRequestController {

    private final SupportRequestService supportRequestService;
    private final AccessControlService accessControl;

    public SupportRequestController(
            SupportRequestService supportRequestService) {
        this(supportRequestService, null);
    }

    @Autowired
    public SupportRequestController(
            SupportRequestService supportRequestService,
            AccessControlService accessControl) {

        this.supportRequestService = supportRequestService;
        this.accessControl = accessControl;
    }

    public ResponseEntity<Map<String, Object>> createSupportRequest(
            CreateSupportRequest request) {
        return createSupportRequest(request, null);
    }

    // FR-94: Khách hàng gui yêu cau ho tro
    @PostMapping
    public ResponseEntity<Map<String, Object>> createSupportRequest(
            @RequestBody CreateSupportRequest request,
            @RequestHeader(
                    value = "Authorization",
                    required = false
            ) String authorization) {

        try {
            if (request == null) {
                throw new IllegalArgumentException(
                        "Thông tin yêu cầu hỗ trợ không hợp lệ."
                );
            }

            SupportRequest supportRequest = new SupportRequest();

            supportRequest.setCustomerName(request.customerName());
            supportRequest.setCustomerEmail(request.customerEmail());
            supportRequest.setSubject(request.subject());
            supportRequest.setMessage(request.message());

            // Xác nhận khách hàng từ phiên đăng nhập
            Long customerUserId = null;

            if (authorization != null && !authorization.isBlank()) {

                User customer = accessControl.authenticate(authorization)
                        .orElse(null);

                if (customer == null) {
                    return ResponseEntity.status(401).body(Map.of(
                            "success", false,
                            "message", "Phiên đăng nhập đã hết hạn."
                    ));
                }

                if (!accessControl.isCustomer(customer)) {
                    return ResponseEntity.status(403).body(Map.of(
                            "success", false,
                            "message", "Tài khoản không có quyền yêu cầu"
                    ));
                }

                customerUserId = customer.getId();
                supportRequest.setCustomerEmail(customer.getEmail());
            }

            SupportRequest saved = customerUserId == null
                    ? supportRequestService.createSupportRequest(supportRequest)
                    : supportRequestService.createSupportRequest(
                            supportRequest, customerUserId);

            Map<String, Object> response = Map.of(
                    "success", true,
                    "message", "Gửi yêu cầu hỗ trợ thành công.",
                    "requestId", saved.getId(),
                    "status", saved.getStatus()
            );

            return ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(response);

        } catch (IllegalArgumentException e) {

            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", e.getMessage()
            ));
        }
    }
}