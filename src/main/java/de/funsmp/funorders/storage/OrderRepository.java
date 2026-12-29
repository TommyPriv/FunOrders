package de.funsmp.funorders.storage;

import de.funsmp.funorders.model.Order;

import java.io.File;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

public final class OrderRepository implements AutoCloseable {
    private final Connection connection;

    public OrderRepository(File file) throws SQLException {
        file.getParentFile().mkdirs();
        connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL");
            s.execute("PRAGMA foreign_keys=ON");
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS orders(
                  id INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, material TEXT NOT NULL,
                  amount INTEGER NOT NULL CHECK(amount>0), remaining INTEGER NOT NULL CHECK(remaining>=0),
                  price_each TEXT NOT NULL, created_at INTEGER NOT NULL, expires_at INTEGER NOT NULL,
                  status TEXT NOT NULL, reserved TEXT NOT NULL, item_data TEXT NOT NULL DEFAULT '')
                """);
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS deliveries(
                  id INTEGER PRIMARY KEY AUTOINCREMENT, order_id INTEGER NOT NULL, supplier TEXT NOT NULL,
                  amount INTEGER NOT NULL, total TEXT NOT NULL, item_blob TEXT NOT NULL,
                  state TEXT NOT NULL, created_at INTEGER NOT NULL,
                  FOREIGN KEY(order_id) REFERENCES orders(id))
                """);
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS refunds(
                  id INTEGER PRIMARY KEY AUTOINCREMENT, order_id INTEGER NOT NULL UNIQUE,
                  player TEXT NOT NULL, amount TEXT NOT NULL, state TEXT NOT NULL, created_at INTEGER NOT NULL,
                  FOREIGN KEY(order_id) REFERENCES orders(id))
                """);
            s.executeUpdate("""
                CREATE TABLE IF NOT EXISTS transactions(
                  id INTEGER PRIMARY KEY AUTOINCREMENT, order_id INTEGER NOT NULL, player TEXT NOT NULL,
                  kind TEXT NOT NULL, amount TEXT NOT NULL, created_at INTEGER NOT NULL)
                """);
            try(ResultSet columns=s.executeQuery("PRAGMA table_info(orders)")) {
                boolean hasItemData=false;
                while(columns.next()) if(columns.getString("name").equalsIgnoreCase("item_data")) hasItemData=true;
                if(!hasItemData) s.executeUpdate("ALTER TABLE orders ADD COLUMN item_data TEXT NOT NULL DEFAULT ''");
            }
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_orders_status_expiry ON orders(status,expires_at)");
            s.executeUpdate("CREATE INDEX IF NOT EXISTS idx_orders_material ON orders(material,status)");
        }
    }

    public synchronized long create(UUID owner, String material, int amount, BigDecimal price, long expires, BigDecimal reserve, String itemData) throws SQLException {
        connection.setAutoCommit(false);
        try (PreparedStatement p = connection.prepareStatement(
                "INSERT INTO orders(owner,material,amount,remaining,price_each,created_at,expires_at,status,reserved,item_data) VALUES(?,?,?,?,?,?,?,'OPEN',?,?)",
                Statement.RETURN_GENERATED_KEYS)) {
            long now = System.currentTimeMillis();
            p.setString(1, owner.toString()); p.setString(2, material); p.setInt(3, amount); p.setInt(4, amount);
            p.setString(5, price.toPlainString()); p.setLong(6, now); p.setLong(7, expires); p.setString(8, reserve.toPlainString()); p.setString(9,itemData);
            p.executeUpdate();
            try (ResultSet keys = p.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("No order id returned");
                long id = keys.getLong(1);
                transaction(id, owner, "RESERVE", reserve);
                connection.commit(); return id;
            }
        } catch (SQLException ex) { connection.rollback(); throw ex; }
        finally { connection.setAutoCommit(true); }
    }

    private void transaction(long id, UUID player, String kind, BigDecimal amount) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO transactions(order_id,player,kind,amount,created_at) VALUES(?,?,?,?,?)")) {
            p.setLong(1,id); p.setString(2,player.toString()); p.setString(3,kind); p.setString(4,amount.toPlainString()); p.setLong(5,System.currentTimeMillis()); p.executeUpdate();
        }
    }

    public synchronized Optional<Order> find(long id) throws SQLException {
        try (PreparedStatement p=connection.prepareStatement("SELECT * FROM orders WHERE id=?")) {
            p.setLong(1,id); try(ResultSet r=p.executeQuery()){ return r.next()?Optional.of(map(r)):Optional.empty(); }
        }
    }

    public synchronized List<Order> openOrders(String material, int limit) throws SQLException {
        return openOrders(material,limit,"newest");
    }

    public synchronized List<Order> openOrders(String material, int limit, String sort) throws SQLException {
        String ordering=switch(sort==null?"newest":sort.toLowerCase(Locale.ROOT)) {
            case "price" -> "price_each DESC,created_at DESC";
            case "quantity" -> "remaining DESC,created_at DESC";
            case "oldest" -> "created_at ASC";
            default -> "created_at DESC";
        };
        String sql="SELECT * FROM orders WHERE status='OPEN' AND remaining>0 AND expires_at>? " +
                (material == null ? "" : "AND material=? ") + "ORDER BY "+ordering+" LIMIT ?";
        try(PreparedStatement p=connection.prepareStatement(sql)) {
            int i=1; p.setLong(i++,System.currentTimeMillis()); if(material!=null)p.setString(i++,material);
            p.setInt(i,limit); try(ResultSet r=p.executeQuery()){ List<Order> out=new ArrayList<>(); while(r.next())out.add(map(r)); return out; }
        }
    }

    public synchronized List<Order> own(UUID owner) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("SELECT * FROM orders WHERE owner=? AND status IN ('OPEN','FILLED') ORDER BY created_at DESC")) {
            p.setString(1,owner.toString()); try(ResultSet r=p.executeQuery()){ List<Order> out=new ArrayList<>(); while(r.next())out.add(map(r)); return out; }
        }
    }

    public synchronized int countOpen(UUID owner) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("SELECT COUNT(*) FROM orders WHERE owner=? AND status='OPEN'")) {
            p.setString(1,owner.toString()); try(ResultSet r=p.executeQuery()){ return r.next()?r.getInt(1):0; }
        }
    }

    public synchronized BigDecimal cancel(long id, UUID owner) throws SQLException {
        connection.setAutoCommit(false);
        try(PreparedStatement p=connection.prepareStatement("SELECT remaining,price_each,reserved,status,owner FROM orders WHERE id=?")) {
            p.setLong(1,id); try(ResultSet r=p.executeQuery()) {
                if(!r.next() || !r.getString("owner").equals(owner.toString()) || !r.getString("status").equals("OPEN")) { connection.rollback(); return null; }
                BigDecimal refund=new BigDecimal(r.getString("reserved"));
                try(PreparedStatement u=connection.prepareStatement("UPDATE orders SET status='CANCELLED',remaining=0,reserved='0' WHERE id=? AND status='OPEN'")) {
                    u.setLong(1,id); if(u.executeUpdate()!=1) { connection.rollback(); return null; }
                }
                transaction(id,owner,"REFUND",refund); if(refund.signum()>0) insertRefund(id,owner,refund); connection.commit(); return refund;
            }
        } catch(SQLException ex){connection.rollback();throw ex;} finally{connection.setAutoCommit(true);}
    }

    public synchronized long completeDelivery(long orderId, UUID supplier, int amount, BigDecimal gross, String itemBlob) throws SQLException {
        connection.setAutoCommit(false);
        try(PreparedStatement p=connection.prepareStatement("SELECT remaining,reserved,status FROM orders WHERE id=?")) {
            p.setLong(1,orderId);
            try(ResultSet r=p.executeQuery()) {
                if(!r.next() || !r.getString("status").equals("OPEN") || amount<1 || amount>r.getInt("remaining"))
                    throw new SQLException("Order no longer available");
                int remaining=r.getInt("remaining")-amount;
                BigDecimal reserve=new BigDecimal(r.getString("reserved")).subtract(gross);
                if(reserve.signum()<0) throw new SQLException("Reserved balance underflow");
                long deliveryId;
                try(PreparedStatement d=connection.prepareStatement(
                        "INSERT INTO deliveries(order_id,supplier,amount,total,item_blob,state,created_at) VALUES(?,?,?,?,?,'PENDING',?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    d.setLong(1,orderId); d.setString(2,supplier.toString()); d.setInt(3,amount);
                    d.setString(4,gross.toPlainString()); d.setString(5,itemBlob); d.setLong(6,System.currentTimeMillis());
                    d.executeUpdate();
                    try(ResultSet keys=d.getGeneratedKeys()) {
                        if(!keys.next()) throw new SQLException("No delivery id returned");
                        deliveryId=keys.getLong(1);
                    }
                }
                try(PreparedStatement u=connection.prepareStatement(
                        "UPDATE orders SET remaining=?,reserved=?,status=? WHERE id=? AND status='OPEN'")) {
                    u.setInt(1,remaining); u.setString(2,reserve.toPlainString());
                    u.setString(3,remaining==0?"FILLED":"OPEN"); u.setLong(4,orderId);
                    if(u.executeUpdate()!=1) throw new SQLException("Concurrent order update");
                }
                transaction(orderId,supplier,"PAYOUT_PENDING",gross);
                connection.commit();
                return deliveryId;
            }
        } catch(SQLException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    public synchronized void beginDeliveryPayout(long deliveryId) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE deliveries SET state='PROCESSING' WHERE id=? AND state='PENDING'")) {
            p.setLong(1,deliveryId);
            if(p.executeUpdate()!=1) throw new SQLException("Delivery payout is already being processed or settled");
        }
    }

    public synchronized void markDeliveryPaid(long deliveryId) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE deliveries SET state='PAID' WHERE id=? AND state='PROCESSING'")) {
            p.setLong(1,deliveryId);
            if(p.executeUpdate()!=1) throw new SQLException("Delivery payout is not processing");
        }
    }

    public synchronized void resetDeliveryPayout(long deliveryId) throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE deliveries SET state='PENDING' WHERE id=? AND state='PROCESSING'")) {
            p.setLong(1,deliveryId);
            if(p.executeUpdate()!=1) throw new SQLException("Delivery payout is not processing");
        }
    }

    private void insertRefund(long orderId,UUID player,BigDecimal amount)throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("INSERT INTO refunds(order_id,player,amount,state,created_at) VALUES(?,?,?,'PENDING',?)")) {
            p.setLong(1,orderId);p.setString(2,player.toString());p.setString(3,amount.toPlainString());p.setLong(4,System.currentTimeMillis());p.executeUpdate();
        }
    }

    public synchronized List<Refund> pendingRefunds() throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("SELECT id,player,amount FROM refunds WHERE state='PENDING' ORDER BY id")) {
            try(ResultSet r=p.executeQuery()) {
                List<Refund> result=new ArrayList<>();
                while(r.next())result.add(new Refund(r.getLong("id"),UUID.fromString(r.getString("player")),new BigDecimal(r.getString("amount"))));
                return result;
            }
        }
    }

    public synchronized void beginRefund(long id)throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE refunds SET state='PROCESSING' WHERE id=? AND state='PENDING'")) {
            p.setLong(1,id);if(p.executeUpdate()!=1)throw new SQLException("Refund is already processing or settled");
        }
    }

    public synchronized void markRefundPaid(long id)throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE refunds SET state='PAID' WHERE id=? AND state='PROCESSING'")) {
            p.setLong(1,id);if(p.executeUpdate()!=1)throw new SQLException("Refund is not processing");
        }
    }

    public synchronized void resetRefundPending(long id)throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("UPDATE refunds SET state='PENDING' WHERE id=? AND state='PROCESSING'")) {
            p.setLong(1,id);if(p.executeUpdate()!=1)throw new SQLException("Refund is not processing");
        }
    }

    public synchronized List<Order> expired() throws SQLException {
        try(PreparedStatement p=connection.prepareStatement("SELECT * FROM orders WHERE status='OPEN' AND expires_at<=?")) {
            p.setLong(1,System.currentTimeMillis()); try(ResultSet r=p.executeQuery()){List<Order> out=new ArrayList<>();while(r.next())out.add(map(r));return out;}
        }
    }

    public synchronized BigDecimal expire(long id) throws SQLException {
        connection.setAutoCommit(false);
        try(PreparedStatement p=connection.prepareStatement("SELECT owner,reserved,status FROM orders WHERE id=?")) {
            p.setLong(1,id);try(ResultSet r=p.executeQuery()){
                if(!r.next()||!r.getString("status").equals("OPEN")){connection.rollback();return null;}
                UUID owner=UUID.fromString(r.getString("owner"));BigDecimal refund=new BigDecimal(r.getString("reserved"));
                try(PreparedStatement u=connection.prepareStatement("UPDATE orders SET status='EXPIRED',remaining=0,reserved='0' WHERE id=? AND status='OPEN'")){u.setLong(1,id);if(u.executeUpdate()!=1){connection.rollback();return null;}}
                transaction(id,owner,"REFUND",refund); if(refund.signum()>0) insertRefund(id,owner,refund); connection.commit();return refund;
            }
        }catch(SQLException ex){connection.rollback();throw ex;}finally{connection.setAutoCommit(true);}
    }

    private Order map(ResultSet r)throws SQLException {
        return new Order(r.getLong("id"),UUID.fromString(r.getString("owner")),r.getString("material"),r.getInt("amount"),r.getInt("remaining"),
                new BigDecimal(r.getString("price_each")),r.getLong("created_at"),r.getLong("expires_at"),r.getString("status"),r.getString("item_data"));
    }
    @Override public synchronized void close() throws SQLException { connection.close(); }
}
