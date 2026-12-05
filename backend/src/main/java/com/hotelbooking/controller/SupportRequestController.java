
package com.hotelbooking.controller;

import com.hotelbooking.dto.CreateSupportRequest;
import com.hotelbooking.model.SupportRequest;
import com.hotelbooking.service.SupportRequestService;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/support/requests")
@CrossOrigin(origins = "*")
public class SupportRequestController {

    private final SupportRequestService supportRequestService;

    public SupportRequestController(
            SupportRequestService supportRequestService) {

        this.supportRequestService = supportRequestService;
    }

    // FR-94: Khach hang gui yeu cau ho tro
    @PostMapping
    public ResponseEntity<Map<String, Object>> createSupportRequest(
            @RequestBody CreateSupportRequest request) {

        try {

            if (request == null) {
                throw new IllegalArgumentException(
                        "Thong tin yeu cau ho tro khong hop le."
                );
            }

            // Chi tiep nhan cac truong duoc phep
            SupportRequest supportRequest = new SupportRequest();

            supportRequest.setCustomerName(request.customerName());
            supportRequest.setCustomerEmail(request.customerEmail());
            supportRequest.setSubject(request.subject());
            supportRequest.setMessage(request.message());

            SupportRequest saved =
                    supportRequestService.createSupportRequest(
                            supportRequest
                    );

            Map<String, Object> response = Map.of(
                    "success", true,
                    "message", "Gui yeu cau ho tro thanh cong.",
                    "requestId", saved.getId(),
                    "status", saved.getStatus()
            );

            return ResponseEntity
                    .status(HttpStatus.CREATED)
                    .body(response);

        } catch (IllegalArgumentException e) {

            return ResponseEntity
                    .badRequest()
                    .body(Map.of(
                            "success", false,
                            "message", e.getMessage()
                    ));
        }
    }
}
