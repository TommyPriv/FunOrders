package de.funsmp.funorders.storage;

import java.math.BigDecimal;
import java.util.UUID;

public record Refund(long id, UUID player, BigDecimal amount) {}
