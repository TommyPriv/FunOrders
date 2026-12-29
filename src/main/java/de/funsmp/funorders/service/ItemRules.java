package de.funsmp.funorders.service;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Base64;
import java.util.Set;

public final class ItemRules {
    private static final Set<Material> NEVER = Set.of(Material.AIR, Material.BEDROCK, Material.BARRIER,
            Material.COMMAND_BLOCK, Material.CHAIN_COMMAND_BLOCK, Material.REPEATING_COMMAND_BLOCK,
            Material.STRUCTURE_BLOCK, Material.JIGSAW, Material.DEBUG_STICK);
    private ItemRules() {}

    public static boolean valid(ItemStack item, Set<String> blocked, Set<String> allowed, boolean allowShulkers) {
        if(item==null || item.getType().isAir() || item.getAmount()<1 || NEVER.contains(item.getType())) return false;
        String name=item.getType().name();
        if(!blocked.isEmpty() && blocked.contains(name)) return false;
        if(!allowed.isEmpty() && !allowed.contains(name)) return false;
        if(!allowShulkers && name.endsWith("_SHULKER_BOX") && item.getItemMeta() instanceof org.bukkit.inventory.meta.BlockStateMeta meta
                && meta.getBlockState() instanceof org.bukkit.block.ShulkerBox box && !box.getInventory().isEmpty()) return false;
        if(item.getItemMeta()!=null && item.getItemMeta().hasEnchants() && item.getType().isAir()) return false;
        return true;
    }

    public static String encode(ItemStack item) {
        return Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }
}
