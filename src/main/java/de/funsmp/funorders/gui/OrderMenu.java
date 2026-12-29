package de.funsmp.funorders.gui;

import de.funsmp.funorders.FunOrdersPlugin;
import de.funsmp.funorders.model.Order;
import de.funsmp.funorders.service.OrderService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.math.BigDecimal;

public final class OrderMenu implements Listener {
    private final FunOrdersPlugin plugin;
    private final OrderService service;
    private final MiniMessage mini=MiniMessage.miniMessage();
    private static final class Draft { volatile int phase; int amount; }
    private final Map<UUID,Draft> drafts=new ConcurrentHashMap<>();
    public OrderMenu(FunOrdersPlugin plugin,OrderService service){this.plugin=plugin;this.service=service;}

    private static final class Holder implements InventoryHolder {
        final long orderId;
        final boolean confirm;
        final int page;
        final String sort;
        Inventory inventory;
        Holder(long orderId,boolean confirm,int page,String sort){this.orderId=orderId;this.confirm=confirm;this.page=page;this.sort=sort;}
        @Override public Inventory getInventory(){return inventory;}
    }

    public void open(Player player,int page){open(player,page,"newest");}

    public void open(Player player,int page,String sort){
        try{
            Holder holder=new Holder(-1,false,page,sort);
            Inventory inv=Bukkit.createInventory(holder,54,mini.deserialize(plugin.getConfig().getString("gui.title","<white>Fun</white><aqua>Orders</aqua>")));
            holder.inventory=inv;
            List<Order> orders=service.list(null,sort);
            int start=Math.max(0,page)*45;
            for(int i=start;i<Math.min(orders.size(),start+45);i++){
                Order order=orders.get(i);
                Material material=Material.matchMaterial(order.material());
                ItemStack icon=new ItemStack(material==null?Material.BARRIER:material);
                ItemMeta meta=icon.getItemMeta();
                meta.displayName(mini.deserialize("<aqua>"+order.material().replace('_',' ')+"</aqua> <dark_gray>#"+order.id()));
                List<net.kyori.adventure.text.Component> lore=new ArrayList<>();
                lore.add(mini.deserialize("<gray>Remaining: <white>"+order.remaining()+"</white>/<white>"+order.amount()));
                lore.add(mini.deserialize("<gray>Price each: <aqua>"+order.priceEach().toPlainString()+"</aqua>"));
                String buyer=Bukkit.getOfflinePlayer(order.owner()).getName();
                lore.add(mini.deserialize("<gray>Buyer: <white>"+(buyer==null?"Unknown":buyer)));
                lore.add(mini.deserialize("<yellow>Click to deliver from your main hand"));
                meta.lore(lore);icon.setItemMeta(meta);inv.setItem(i-start,icon);
            }
            inv.setItem(45,button(Material.ARROW,"<yellow>Previous page"));
            inv.setItem(47,button(Material.HOPPER,"<gray>Sort: <aqua>"+sort));
            inv.setItem(49,button(Material.BOOK,"<white>Page "+(page+1)));
            inv.setItem(51,button(Material.PLAYER_HEAD,"<aqua>My orders (see /orders own)"));
            inv.setItem(52,button(Material.EMERALD,"<green>Create order"));
            inv.setItem(53,button(Material.ARROW,"<yellow>Next page"));
            player.openInventory(inv);
        }catch(Exception ex){plugin.getLogger().warning("Could not open orders menu: "+ex.getMessage());}
    }

    private ItemStack button(Material type,String name){
        ItemStack item=new ItemStack(type);ItemMeta meta=item.getItemMeta();
        meta.displayName(mini.deserialize(name));item.setItemMeta(meta);return item;
    }

    private void confirm(Player player,long id,int page,String sort){
        Holder holder=new Holder(id,true,page,sort);
        Inventory inv=Bukkit.createInventory(holder,27,mini.deserialize("<white>Fun</white><aqua>Orders</aqua> <dark_gray>»</dark_gray> <white>Confirm delivery"));
        holder.inventory=inv;
        inv.setItem(11,button(Material.LIME_CONCRETE,"<green>Confirm delivery from main hand"));
        inv.setItem(13,button(Material.PAPER,"<white>Order #"+id));
        inv.setItem(15,button(Material.RED_CONCRETE,"<red>Back"));
        player.openInventory(inv);
    }

    private String nextSort(String current){
        return switch(current){case "newest"->"price";case "price"->"quantity";case "quantity"->"oldest";default->"newest";};
    }

    @EventHandler
    public void chat(AsyncPlayerChatEvent event) {
        Draft draft=drafts.get(event.getPlayer().getUniqueId());
        if(draft==null)return;
        event.setCancelled(true);
        String input=event.getMessage().trim();
        if(input.equalsIgnoreCase("cancel")) {
            drafts.remove(event.getPlayer().getUniqueId());
            event.getPlayer().sendMessage(mini.deserialize("<gray>Order creation cancelled."));
            return;
        }
        if(draft.phase==0) {
            try {
                int amount=Integer.parseInt(input);
                if(amount<1)throw new NumberFormatException();
                draft.amount=amount;draft.phase=1;
                event.getPlayer().sendMessage(mini.deserialize("<aqua>Enter the price per item in coins, e.g. 12.50, or type cancel."));
            } catch(NumberFormatException ex) {
                event.getPlayer().sendMessage(mini.deserialize("<red>Enter a valid positive whole-number quantity."));
            }
            return;
        }
        final BigDecimal price;
        try { price=new BigDecimal(input); }
        catch(NumberFormatException ex) {
            event.getPlayer().sendMessage(mini.deserialize("<red>Enter a valid price such as 12.50, or type cancel."));
            return;
        }
        drafts.remove(event.getPlayer().getUniqueId());
        Bukkit.getScheduler().runTask(plugin,()->{
            try {
                long id=service.create(event.getPlayer(),draft.amount,price);
                event.getPlayer().sendMessage(mini.deserialize("<green>Order #"+id+" published. The full maximum amount was reserved."));
            } catch(Exception ex) {
                event.getPlayer().sendMessage(mini.deserialize("<red>Order creation failed. Check your item, price and available funds."));
                plugin.getLogger().warning("GUI order creation failed for "+event.getPlayer().getUniqueId()+": "+ex.getMessage());
            }
        });
    }

    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player)||!(event.getInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(event.getClickedInventory()==null||event.getClickedInventory()!=event.getView().getTopInventory())return;
        int slot=event.getRawSlot();
        if(holder.confirm){
            if(slot==11){
                try{
                    int held=player.getInventory().getItemInMainHand().getAmount();
                    Order order=service.list(null).stream().filter(o->o.id()==holder.orderId).findFirst().orElse(null);
                    int amount=order==null?0:Math.min(held,order.remaining());
                    if(amount>0&&service.deliver(player,holder.orderId,amount))player.sendMessage(mini.deserialize("<green>Delivery completed and paid."));
                    else player.sendMessage(mini.deserialize("<red>Delivery could not be completed. Check your item and the order status."));
                }catch(Exception ex){plugin.getLogger().severe("Delivery failed for #"+holder.orderId+": "+ex.getMessage());player.sendMessage(mini.deserialize("<red>Delivery failed. Contact staff if the transaction needs review."));}
                player.closeInventory();open(player,holder.page,holder.sort);
            }else if(slot==15)open(player,holder.page,holder.sort);
            return;
        }
        if(slot>=0&&slot<45){
            ItemStack item=event.getCurrentItem();if(item==null||item.getType().isAir())return;
            ItemMeta meta=item.getItemMeta();if(meta==null)return;
            String name=PlainTextComponentSerializer.plainText().serialize(meta.displayName());
            try{long id=Long.parseLong(name.substring(name.lastIndexOf('#')+1));confirm(player,id,holder.page,holder.sort);}catch(Exception ignored){}
        }else if(slot==53)open(player,holder.page+1,holder.sort);
        else if(slot==45)open(player,Math.max(0,holder.page-1),holder.sort);
        else if(slot==47)open(player,0,nextSort(holder.sort));
        else if(slot==52){
            if(!player.hasPermission("funorders.create")){player.sendMessage(mini.deserialize("<red>You cannot create orders."));return;}
            Draft draft=new Draft();drafts.put(player.getUniqueId(),draft);player.closeInventory();
            player.sendMessage(mini.deserialize("<white>Fun</white><aqua>Orders</aqua> <dark_gray>»</dark_gray> <white>Hold the exact item in your main hand. Enter the quantity in chat, or type cancel."));
        }else if(slot==51){
            try{
                List<Order> own=service.own(player.getUniqueId());
                player.sendMessage(mini.deserialize("<aqua>Your orders: <white>"+own.stream().map(o->"#"+o.id()+" "+o.material()+" "+o.remaining()+"/"+o.amount()+" ("+o.status()+")").toList()));
            }catch(Exception ex){player.sendMessage(mini.deserialize("<red>Could not load your orders."));}
        }
    }
}
