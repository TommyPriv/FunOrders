package de.funsmp.funorders.storage;

import de.funsmp.funorders.model.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class OrderRepositoryTest {
    @TempDir Path temp;

    private OrderRepository open() throws Exception {
        return new OrderRepository(temp.resolve("orders.db").toFile());
    }

    @Test
    void createAndPartialDeliveryPersistAcrossRestart() throws Exception {
        UUID buyer=UUID.randomUUID(), seller=UUID.randomUUID();
        long id;
        try(OrderRepository db=open()) {
            id=db.create(buyer,"DIAMOND",64,new BigDecimal("100.00"),
                    System.currentTimeMillis()+60_000,new BigDecimal("6400.00"),"item-prototype");
            long delivery=db.completeDelivery(id,seller,16,new BigDecimal("1600.00"),"dGVzdA==");
            assertEquals(48,db.find(id).orElseThrow().remaining());
            db.beginDeliveryPayout(delivery);
            assertThrows(java.sql.SQLException.class,()->db.beginDeliveryPayout(delivery));
            db.markDeliveryPaid(delivery);
        }
        try(OrderRepository db=open()) {
            Order order=db.find(id).orElseThrow();
            assertEquals(48,order.remaining());
            assertEquals("OPEN",order.status());
            assertEquals(new BigDecimal("100.00"),order.priceEach());
        }
    }

    @Test
    void cancellationRefundsOnlyRemainingReservationAndCannotRepeat() throws Exception {
        UUID buyer=UUID.randomUUID(), seller=UUID.randomUUID();
        try(OrderRepository db=open()) {
            long id=db.create(buyer,"DIAMOND",64,new BigDecimal("100.00"),
                    System.currentTimeMillis()+60_000,new BigDecimal("6400.00"),"item-prototype");
            db.completeDelivery(id,seller,16,new BigDecimal("1600.00"),"dGVzdA==");
            assertEquals(new BigDecimal("4800.00"),db.cancel(id,buyer));
            assertNull(db.cancel(id,buyer));
            assertEquals("CANCELLED",db.find(id).orElseThrow().status());
            var refunds=db.pendingRefunds();
            assertEquals(1,refunds.size());
            assertEquals(new BigDecimal("4800.00"),refunds.getFirst().amount());
            db.beginRefund(refunds.getFirst().id());
            assertThrows(java.sql.SQLException.class,()->db.beginRefund(refunds.getFirst().id()));
            db.resetRefundPending(refunds.getFirst().id());
            db.beginRefund(refunds.getFirst().id());
            db.markRefundPaid(refunds.getFirst().id());
            assertTrue(db.pendingRefunds().isEmpty());
        }
    }

    @Test
    void expiryReturnsRemainingReserveOnlyOnce() throws Exception {
        UUID buyer=UUID.randomUUID(), seller=UUID.randomUUID();
        try(OrderRepository db=open()) {
            long id=db.create(buyer,"EMERALD",10,new BigDecimal("2.50"),
                    System.currentTimeMillis()-1,new BigDecimal("25.00"),"item-prototype");
            db.completeDelivery(id,seller,4,new BigDecimal("10.00"),"dGVzdA==");
            assertEquals(1,db.expired().size());
            assertEquals(new BigDecimal("15.00"),db.expire(id));
            assertNull(db.expire(id));
            assertEquals("EXPIRED",db.find(id).orElseThrow().status());
            assertEquals(new BigDecimal("15.00"),db.pendingRefunds().getFirst().amount());
        }
    }

    @Test
    void cannotDeliverMoreThanRemainingOrDeliverTwiceAfterFill() throws Exception {
        UUID buyer=UUID.randomUUID(), seller=UUID.randomUUID();
        try(OrderRepository db=open()) {
            long id=db.create(buyer,"GOLD_INGOT",8,new BigDecimal("3.00"),
                    System.currentTimeMillis()+60_000,new BigDecimal("24.00"),"item-prototype");
            assertThrows(java.sql.SQLException.class,()->db.completeDelivery(id,seller,9,new BigDecimal("27.00"),"eA=="));
            db.completeDelivery(id,seller,8,new BigDecimal("24.00"),"eA==");
            assertEquals("FILLED",db.find(id).orElseThrow().status());
            assertThrows(java.sql.SQLException.class,()->db.completeDelivery(id,seller,1,new BigDecimal("3.00"),"eA=="));
        }
    }
}
