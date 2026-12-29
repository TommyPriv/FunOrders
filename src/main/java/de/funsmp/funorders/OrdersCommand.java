package de.funsmp.funorders;

import de.funsmp.funorders.gui.OrderMenu;
import de.funsmp.funorders.service.OrderService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.math.BigDecimal;
import java.util.List;

public final class OrdersCommand implements CommandExecutor, TabCompleter {
    private final FunOrdersPlugin plugin; private final OrderService service; private final OrderMenu menu;
    private final MiniMessage mini=MiniMessage.miniMessage();
    public OrdersCommand(FunOrdersPlugin plugin,OrderService service,OrderMenu menu){this.plugin=plugin;this.service=service;this.menu=menu;}

    private void send(CommandSender sender,String key){sender.sendMessage(mini.deserialize("<white>Fun</white><aqua>Orders</aqua> <dark_gray>»</dark_gray> <white>"+plugin.message(key)));}
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(args.length==0){if(!(sender instanceof Player p)){send(sender,"player-only");return true;}if(!p.hasPermission("funorders.use")){send(sender,"no-permission");return true;}menu.open(p,0);return true;}
        switch(args[0].toLowerCase()){
            case "create" -> {
                if(!(sender instanceof Player p)){send(sender,"player-only");return true;}
                if(!p.hasPermission("funorders.create")){send(sender,"no-permission");return true;}
                if(args.length<3){sender.sendMessage("Hold the requested item and use /orders create <amount> <price-per-item>.");return true;}
                try{long id=service.create(p,Integer.parseInt(args[1]),new BigDecimal(args[2]));sender.sendMessage(mini.deserialize("<green>Order #"+id+" published. The full maximum amount was reserved."));}
                catch(IllegalArgumentException ex){send(sender,ex.getMessage().equals("invalid-item")?"invalid-item":"invalid-price");}
                catch(IllegalStateException ex){send(sender,ex.getMessage().equals("max-orders")?"max-orders":"insufficient-funds");}
                catch(Exception ex){plugin.getLogger().severe("Create order failed: "+ex.getMessage());send(sender,"generic-error");}
            }
            case "search" -> {
                if(!(sender instanceof Player p)){send(sender,"player-only");return true;}
                if(!p.hasPermission("funorders.use")){send(sender,"no-permission");return true;}
                if(args.length<2){send(sender,"usage");return true;}
                String material=args[1].toUpperCase(java.util.Locale.ROOT);
                if(org.bukkit.Material.matchMaterial(material)==null){send(sender,"invalid-item");return true;}
                try{var found=service.list(material).stream().limit(10).toList();if(found.isEmpty())p.sendMessage(mini.deserialize("<gray>No open orders for "+material+"."));else p.sendMessage(mini.deserialize("<aqua>Orders for "+material+": <white>"+found.stream().map(o->"#"+o.id()+" "+o.remaining()+"x @ "+o.priceEach()).toList()));}
                catch(Exception ex){send(sender,"generic-error");}
            }
            case "own" -> {
                if(!(sender instanceof Player p)){send(sender,"player-only");return true;}
                if(!p.hasPermission("funorders.use")){send(sender,"no-permission");return true;}
                try{p.sendMessage(mini.deserialize("<aqua>Your open orders: <white>"+service.own(p.getUniqueId()).stream().map(o->"#"+o.id()+" "+o.material()+" "+o.remaining()+"/"+o.amount()).toList()));}
                catch(Exception ex){send(sender,"generic-error");}
            }
            case "cancel" -> {
                if(!(sender instanceof Player p)||args.length<2){send(sender,"usage");return true;}
                if(!p.hasPermission("funorders.use")){send(sender,"no-permission");return true;}
                try{if(service.cancel(p,Long.parseLong(args[1])))sender.sendMessage(mini.deserialize("<green>Order cancelled. Remaining funds have been queued for refund processing."));else send(sender,"not-found");}
                catch(Exception ex){send(sender,"generic-error");}
            }
            case "reload" -> {
                if(!sender.hasPermission("funorders.admin.reload")){send(sender,"no-permission");return true;}
                plugin.reloadConfig();plugin.reloadMessages();send(sender,"reload");
            }
            default -> send(sender,"usage");
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(args.length==1)return List.of("create","search","own","cancel","reload").stream().filter(s->s.startsWith(args[0].toLowerCase())).toList();
        return List.of();
    }
}
