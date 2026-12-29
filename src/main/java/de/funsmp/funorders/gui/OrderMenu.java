package de.funsmp.funorders.gui;

import de.funsmp.funorders.FunOrdersPlugin;
import de.funsmp.funorders.model.Order;
import de.funsmp.funorders.service.OrderService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

public final class OrderMenu implements Listener {
    private final FunOrdersPlugin plugin; private final OrderService service;
    private final MiniMessage mini=MiniMessage.miniMessage();
    public OrderMenu(FunOrdersPlugin plugin,OrderService service){this.plugin=plugin;this.service=service;}

    private static final class Holder implements InventoryHolder {
        final long orderId; final boolean confirm; Inventory inventory;
        Holder(long orderId,boolean confirm){this.orderId=orderId;this.confirm=confirm;}
        @Override public Inventory getInventory(){return inventory;}
    }

    public void open(Player player,int page){
        try{
            Holder holder=new Holder(-1,false);
            Inventory inv=Bukkit.createInventory(holder,54,mini.deserialize(plugin.getConfig().getString("gui.title","<white>Fun</white><aqua>Orders</aqua>")));
            holder.inventory=inv;
            List<Order> orders=service.list(null);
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
                lore.add(mini.deserialize("<gray>Buyer: <white>"+Bukkit.getOfflinePlayer(order.owner()).getName()));
                lore.add(mini.deserialize("<yellow>Click to deliver items"));
                meta.lore(lore);icon.setItemMeta(meta);inv.setItem(i-start,icon);
            }
            inv.setItem(45,button(Material.ARROW,"<yellow>Previous page"));
            inv.setItem(49,button(Material.BOOK,"<white>Page "+(page+1)));
            inv.setItem(53,button(Material.ARROW,"<yellow>Next page"));
            player.openInventory(inv);
        }catch(Exception ex){plugin.getLogger().warning("Could not open orders menu: "+ex.getMessage());}
    }

    private ItemStack button(Material type,String name){ItemStack item=new ItemStack(type);ItemMeta meta=item.getItemMeta();meta.displayName(mini.deserialize(name));item.setItemMeta(meta);return item;}

    private void confirm(Player player,long id){
        Holder holder=new Holder(id,true);
        Inventory inv=Bukkit.createInventory(holder,27,mini.deserialize("<white>Fun</white><aqua>Orders</aqua> <dark_gray>»</dark_gray> <white>Confirm delivery"));
        holder.inventory=inv;
        inv.setItem(11,button(Material.LIME_CONCRETE,"<green>Confirm delivery from main hand"));
        inv.setItem(13,button(Material.PAPER,"<white>Order #"+id));
        inv.setItem(15,button(Material.RED_CONCRETE,"<red>Back"));
        player.openInventory(inv);
    }

    @EventHandler public void click(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player)||!(event.getInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(event.getClickedInventory()==null||event.getClickedInventory()!=event.getView().getTopInventory())return;
        int slot=event.getRawSlot();
        if(holder.confirm){
            if(slot==11){
                try{
                    int amount=player.getInventory().getItemInMainHand().getAmount();
                    if(service.deliver(player,holder.orderId,amount))player.sendMessage(mini.deserialize("<green>Delivery completed and paid."));
                    else player.sendMessage(mini.deserialize("<red>Delivery could not be completed. Check the item in your main hand and the order status."));
                }catch(Exception ex){plugin.getLogger().severe("Delivery failed for #"+holder.orderId+": "+ex.getMessage());player.sendMessage(mini.deserialize("<red>Delivery failed safely. Contact staff if items were removed."));}
                player.closeInventory();open(player,0);
            }else if(slot==15)open(player,0);
            return;
        }
        if(slot>=0&&slot<45){
            ItemStack item=event.getCurrentItem();if(item==null||item.getType().isAir())return;
            ItemMeta meta=item.getItemMeta();if(meta==null)return;
            String name=net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(meta.displayName());
            try{long id=Long.parseLong(name.substring(name.lastIndexOf('#')+1));confirm(player,id);}catch(Exception ignored){}
        }else if(slot==53)open(player,1);
        else if(slot==45)open(player,0);
    }
}
