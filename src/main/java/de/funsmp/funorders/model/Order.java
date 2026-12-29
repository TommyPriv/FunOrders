package de.funsmp.funorders.model;

import java.math.BigDecimal;
import java.util.UUID;

public record Order(long id, UUID owner, String material, int amount, int remaining,
                    BigDecimal priceEach, long createdAt, long expiresAt, String status, String itemData) {
    public BigDecimal remainingValue() {
        return priceEach.multiply(BigDecimal.valueOf(remaining));
    }
}
