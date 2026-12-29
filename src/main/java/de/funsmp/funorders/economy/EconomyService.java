package de.funsmp.funorders.economy;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

public final class EconomyService {
    private Economy provider;

    public boolean hook() {
        RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
        provider = registration == null ? null : registration.getProvider();
        return provider != null;
    }

    public boolean available() { return provider != null; }

    public boolean withdraw(UUID player, BigDecimal amount) {
        valid(amount);
        if(provider==null)hook();
        return provider != null && provider.withdrawPlayer(Bukkit.getOfflinePlayer(player), amount.doubleValue()).transactionSuccess();
    }

    public boolean deposit(UUID player, BigDecimal amount) {
        valid(amount);
        if(provider==null)hook();
        return provider != null && provider.depositPlayer(Bukkit.getOfflinePlayer(player), amount.doubleValue()).transactionSuccess();
    }

    private void valid(BigDecimal amount) {
        if (amount == null || amount.signum() < 0 || amount.scale() > 2 || !Double.isFinite(amount.doubleValue()))
            throw new IllegalArgumentException("Invalid money amount");
    }

    public static BigDecimal money(BigDecimal value) {
        if (value == null || value.signum() <= 0) throw new IllegalArgumentException("Amount must be positive");
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
