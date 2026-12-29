package de.funsmp.funorders.service;

import de.funsmp.funorders.economy.EconomyService;
import de.funsmp.funorders.model.Order;
import de.funsmp.funorders.storage.OrderRepository;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.*;

public final class OrderService {
    private final OrderRepository repository;
    private final EconomyService economy;
    private final org.bukkit.plugin.java.JavaPlugin plugin;
    private final Set<Long> inFlight=Collections.synchronizedSet(new HashSet<>());

    public OrderService(OrderRepository repository, EconomyService economy, org.bukkit.plugin.java.JavaPlugin plugin) {
        this.repository=repository;this.economy=economy;this.plugin=plugin;
    }

    public long create(Player player, int amount, BigDecimal price) throws Exception {
        ItemStack hand=player.getInventory().getItemInMainHand();
        Set<String> blocked=new HashSet<>(plugin.getConfig().getStringList("orders.blocked-materials"));
        Set<String> allowed=new HashSet<>(plugin.getConfig().getStringList("orders.allowed-materials"));
        if(!ItemRules.valid(hand,blocked,allowed, !plugin.getConfig().getBoolean("orders.exclude-shulker-contents",true)))
            throw new IllegalArgumentException("invalid-item");
        int max=plugin.getConfig().getInt("orders.max-amount",2304);
        if(amount<1||amount>max)throw new IllegalArgumentException("invalid-amount");
        BigDecimal unit=EconomyService.money(price);
        BigDecimal min=plugin.getConfig().getBigDecimal("orders.min-price",new BigDecimal("0.01"));
        BigDecimal maxPrice=plugin.getConfig().getBigDecimal("orders.max-price",new BigDecimal("1000000"));
        if(unit.compareTo(min)<0||unit.compareTo(maxPrice)>0)throw new IllegalArgumentException("invalid-price");
        if(repository.countOpen(player.getUniqueId())>=plugin.getConfig().getInt("orders.max-open-per-player",5))throw new IllegalStateException("max-orders");
        BigDecimal gross=unit.multiply(BigDecimal.valueOf(amount)).setScale(2,RoundingMode.UNNECESSARY);
        BigDecimal fee=plugin.getConfig().getBigDecimal("orders.fee-percent",BigDecimal.ZERO);
        if(fee.signum()<0||fee.compareTo(new BigDecimal("100"))>=0)throw new IllegalArgumentException("invalid-price");
        BigDecimal reserve=gross;
        if(!economy.withdraw(player.getUniqueId(),reserve))throw new IllegalStateException("insufficient-funds");
        try {
            long expiry=System.currentTimeMillis()+plugin.getConfig().getLong("orders.expiry-hours",168)*3_600_000L;
            return repository.create(player.getUniqueId(),hand.getType().name(),amount,unit,expiry,reserve);
        } catch(Exception ex) {
            economy.deposit(player.getUniqueId(),reserve);
            throw ex;
        }
    }

    public boolean cancel(Player player,long id)throws Exception {
        BigDecimal refund=repository.cancel(id,player.getUniqueId());
        return refund!=null && (refund.signum()==0 || economy.deposit(player.getUniqueId(),refund));
    }

    public boolean deliver(Player supplier,long id,int amount)throws Exception {
        if(!inFlight.add(id))return false;
        try {
            Order order=repository.find(id).orElse(null);
            if(order==null||!order.status().equals("OPEN")||order.owner().equals(supplier.getUniqueId())||amount<1||amount>order.remaining())return false;
            if(!plugin.getConfig().getBoolean("orders.allow-partial-deliveries",true)&&amount!=order.remaining())return false;
            ItemStack offered=supplier.getInventory().getItemInMainHand();
            if(offered.getType()!=Material.matchMaterial(order.material())||offered.getAmount()<amount)return false;
            ItemStack transfer=offered.clone();transfer.setAmount(amount);
            BigDecimal payout=order.priceEach().multiply(BigDecimal.valueOf(amount)).setScale(2,RoundingMode.UNNECESSARY);
            ItemStack removed=offered.clone();removed.setAmount(amount);
            if(offered.getAmount()==amount)supplier.getInventory().setItemInMainHand(null);
            else {offered.setAmount(offered.getAmount()-amount);supplier.getInventory().setItemInMainHand(offered);}
            try {
                repository.completeDelivery(id,supplier.getUniqueId(),amount,payout,ItemRules.encode(transfer));
            } catch(Exception ex) {
                Map<Integer,ItemStack> leftovers=supplier.getInventory().addItem(transfer);
                leftovers.values().forEach(item->supplier.getWorld().dropItemNaturally(supplier.getLocation(),item));
                throw ex;
            }
            if(!economy.deposit(supplier.getUniqueId(),payout)) {
                plugin.getLogger().severe("Payout failed for delivery on order #"+id+"; delivery is persisted for manual recovery.");
                return false;
            }
            Order updated=repository.find(id).orElse(order);
            if(updated.remaining()==0) {
                BigDecimal unused=new BigDecimal("0.00");
                if(updated.owner()!=null) {
                    // A fully filled order has no unused reservation.
                }
            }
            return true;
        } finally {inFlight.remove(id);}
    }

    public List<Order> list(String material)throws SQLException{return repository.openOrders(material,100);}
    public List<Order> own(UUID uuid)throws SQLException{return repository.own(uuid);}
    public void expire() {
        try {
            for(Order order:repository.expired()) {
                BigDecimal refund=repository.expire(order.id());
                if(refund!=null && refund.signum()>0 && !economy.deposit(order.owner(),refund))
                    plugin.getLogger().severe("Could not refund expired order #"+order.id()+" to "+order.owner());
            }
        } catch(Exception ex){plugin.getLogger().severe("Expiry processing failed: "+ex.getMessage());}
    }
}
