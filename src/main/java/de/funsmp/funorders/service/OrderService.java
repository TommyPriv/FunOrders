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

    private BigDecimal decimal(String path,String fallback) {
        try { return new BigDecimal(plugin.getConfig().getString(path,fallback)); }
        catch(NumberFormatException ex) { throw new IllegalArgumentException("Invalid numeric config: "+path,ex); }
    }

    public long create(Player player, int amount, BigDecimal price) throws Exception {
        ItemStack hand=player.getInventory().getItemInMainHand();
        Set<String> blocked=new HashSet<>(plugin.getConfig().getStringList("orders.blocked-materials"));
        Set<String> allowed=new HashSet<>(plugin.getConfig().getStringList("orders.allowed-materials"));
        if(!ItemRules.valid(hand,blocked,allowed,!plugin.getConfig().getBoolean("orders.exclude-shulker-contents",true)))
            throw new IllegalArgumentException("invalid-item");
        int max=plugin.getConfig().getInt("orders.max-amount",2304);
        if(amount<1||amount>max)throw new IllegalArgumentException("invalid-amount");
        BigDecimal unit=EconomyService.money(price);
        if(unit.compareTo(decimal("orders.min-price","0.01"))<0||unit.compareTo(decimal("orders.max-price","1000000.00"))>0)
            throw new IllegalArgumentException("invalid-price");
        if(repository.countOpen(player.getUniqueId())>=plugin.getConfig().getInt("orders.max-open-per-player",5))
            throw new IllegalStateException("max-orders");
        BigDecimal reserve=unit.multiply(BigDecimal.valueOf(amount)).setScale(2,RoundingMode.UNNECESSARY);
        BigDecimal fee=decimal("orders.fee-percent","0.0");
        if(fee.signum()<0||fee.compareTo(new BigDecimal("100"))>=0)throw new IllegalArgumentException("invalid-price");
        if(!economy.withdraw(player.getUniqueId(),reserve))throw new IllegalStateException("insufficient-funds");
        try {
            long expiry=System.currentTimeMillis()+plugin.getConfig().getLong("orders.expiry-hours",168)*3_600_000L;
            ItemStack prototype=hand.clone();prototype.setAmount(1);
            return repository.create(player.getUniqueId(),hand.getType().name(),amount,unit,expiry,reserve,ItemRules.encode(prototype));
        } catch(Exception ex) {
            if(!economy.deposit(player.getUniqueId(),reserve))
                plugin.getLogger().severe("Create rollback refund failed for "+player.getUniqueId()+" amount "+reserve);
            throw ex;
        }
    }

    public boolean cancel(Player player,long id)throws Exception {
        BigDecimal refund=repository.cancel(id,player.getUniqueId());
        if(refund==null)return false;
        processRefunds();
        return true;
    }

    public void processRefunds() {
        try {
            for(var refund:repository.pendingRefunds()) {
                repository.beginRefund(refund.id());
                if(economy.deposit(refund.player(),refund.amount())) {
                    repository.markRefundPaid(refund.id());
                } else {
                    repository.resetRefundPending(refund.id());
                    plugin.getLogger().warning("Refund #"+refund.id()+" remains pending for "+refund.player()+" amount "+refund.amount());
                }
            }
        } catch(Exception ex) {
            plugin.getLogger().severe("Refund processing stopped: "+ex.getMessage());
        }
    }

    public boolean deliver(Player supplier,long id,int amount)throws Exception {
        if(!inFlight.add(id))return false;
        try {
            Order order=repository.find(id).orElse(null);
            if(order==null||!order.status().equals("OPEN")||order.owner().equals(supplier.getUniqueId())||amount<1||amount>order.remaining())return false;
            if(!plugin.getConfig().getBoolean("orders.allow-partial-deliveries",true)&&amount!=order.remaining())return false;
            ItemStack offered=supplier.getInventory().getItemInMainHand();
            Material expected=Material.matchMaterial(order.material());
            if(expected==null||offered.getType()!=expected||offered.getAmount()<amount)return false;
            ItemStack prototype=offered.clone();prototype.setAmount(1);
            if(!order.itemData().isEmpty()&&!ItemRules.encode(prototype).equals(order.itemData()))return false;
            Set<String> blocked=new HashSet<>(plugin.getConfig().getStringList("orders.blocked-materials"));
            Set<String> allowed=new HashSet<>(plugin.getConfig().getStringList("orders.allowed-materials"));
            if(!ItemRules.valid(offered,blocked,allowed,!plugin.getConfig().getBoolean("orders.exclude-shulker-contents",true)))return false;
            ItemStack transfer=offered.clone();transfer.setAmount(amount);
            BigDecimal gross=order.priceEach().multiply(BigDecimal.valueOf(amount)).setScale(2,RoundingMode.UNNECESSARY);
            BigDecimal feeRate=decimal("orders.fee-percent","0.0");
            BigDecimal payout=gross.multiply(BigDecimal.ONE.subtract(feeRate.movePointLeft(2))).setScale(2,RoundingMode.DOWN);
            if(offered.getAmount()==amount)supplier.getInventory().setItemInMainHand(null);
            else {offered.setAmount(offered.getAmount()-amount);supplier.getInventory().setItemInMainHand(offered);}
            long deliveryId;
            try {
                deliveryId=repository.completeDelivery(id,supplier.getUniqueId(),amount,gross,ItemRules.encode(transfer));
            } catch(Exception ex) {
                Map<Integer,ItemStack> leftovers=supplier.getInventory().addItem(transfer);
                leftovers.values().forEach(item->supplier.getWorld().dropItemNaturally(supplier.getLocation(),item));
                throw ex;
            }
            repository.beginDeliveryPayout(deliveryId);
            if(payout.signum()>0&&!economy.deposit(supplier.getUniqueId(),payout)) {
                repository.resetDeliveryPayout(deliveryId);
                plugin.getLogger().severe("Payout failed for delivery on order #"+id+"; delivery remains PENDING for staff reconciliation.");
                return false;
            }
            repository.markDeliveryPaid(deliveryId);
            return true;
        } finally {inFlight.remove(id);}
    }

    public List<Order> list(String material)throws SQLException{return list(material,"newest");}
    public List<Order> list(String material,String sort)throws SQLException{return repository.openOrders(material,100,sort);}
    public List<Order> own(UUID uuid)throws SQLException{return repository.own(uuid);}
    public void expire() {
        try {
            for(Order order:repository.expired()) repository.expire(order.id());
            processRefunds();
        } catch(Exception ex){plugin.getLogger().severe("Expiry processing failed: "+ex.getMessage());}
    }
}
