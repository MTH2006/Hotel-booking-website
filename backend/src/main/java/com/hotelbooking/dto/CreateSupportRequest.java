
package com.hotelbooking.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record CreateSupportRequest(
        String customerName,
        String customerEmail,
        String subject,
        String message
) {
}
