package com.example.marketing.campaign.interfaces.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of reject and offline.
 */
public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
}
