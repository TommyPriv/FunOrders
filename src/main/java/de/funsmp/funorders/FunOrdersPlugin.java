package de.funsmp.funorders;

import de.funsmp.funorders.economy.EconomyService;
import de.funsmp.funorders.gui.OrderMenu;
import de.funsmp.funorders.service.OrderService;
import de.funsmp.funorders.storage.OrderRepository;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;

public final class FunOrdersPlugin extends JavaPlugin {
    private OrderRepository repository;
    private OrderService orders;
    private EconomyService economy;
    private YamlConfiguration messages;

    @Override public void onEnable() {
        saveDefaultConfig();
        saveResource("messages.yml",false);
        reloadMessages();
        economy=new EconomyService();
        if(!economy.hook()) getLogger().warning("Vault economy provider unavailable. Order commands are disabled until one is installed.");
        try {
            File database=new File(getDataFolder(),getConfig().getString("database.file","orders.db"));
            repository=new OrderRepository(database);
            orders=new OrderService(repository,economy,this);
        } catch(SQLException ex) {
            getLogger().severe("Could not open orders database: "+ex.getMessage()); Bukkit.getPluginManager().disablePlugin(this);return;
        }
        OrderMenu menu=new OrderMenu(this,orders);
        getCommand("orders").setExecutor(new OrdersCommand(this,orders,menu));
        getCommand("orders").setTabCompleter(new OrdersCommand(this,orders,menu));
        Bukkit.getPluginManager().registerEvents(menu,this);
        orders.processRefunds();
        Bukkit.getScheduler().runTaskTimer(this,orders::expire,1200L,1200L);
        getLogger().info("FunOrders enabled.");
    }

    @Override public void onDisable() {
        if(repository!=null)try{repository.close();}catch(SQLException ex){getLogger().severe("Database close failed: "+ex.getMessage());}
    }

    public void reloadMessages(){messages=YamlConfiguration.loadConfiguration(new File(getDataFolder(),"messages.yml"));}
    public String message(String key){return messages.getString(key,"<red>Missing message: "+key);}
    public OrderService orders(){return orders;}
    public EconomyService economy(){return economy;}
}
