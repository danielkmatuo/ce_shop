package server;

import shared.Cart;
import shared.Order;
import shared.Product;

import java.util.ArrayList;
import java.util.List;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.Op;
import org.apache.zookeeper.data.Stat;

public final class OrderProcessor {
    private final ZooKeeper zk;
    private final Catalog catalog;
    private final CartStore cartStore;
    private final OrderStore orderStore;
    private final Queue queue;

    public OrderProcessor(ZooKeeper zk, Catalog catalog, CartStore cartStore, OrderStore orderStore, Queue queue) {
        this.zk = zk;
        this.catalog = catalog;
        this.cartStore = cartStore;
        this.orderStore = orderStore;
        this.queue = queue;
    }

    private void ensureLeadership(String leaderPath) throws Exception {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException();
        }

        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("ZooKeeper session is not connected.");
        }

        if (zk.exists(leaderPath, false) == null) {
            throw new IllegalStateException("Leadership has been lost.");
        }
    }

    public void run(String leaderPath) throws Exception {
        System.out.println("[PROCESSOR] Started.");

        while (true) {
            ensureLeadership(leaderPath);

            Queue.Entry entry = queue.awaitHead();

            ensureLeadership(leaderPath);

            try {
                process(entry, leaderPath);
            } catch (KeeperException.BadVersionException e) {
                System.out.println("[PROCESSOR] Version conflict. Retrying.");
            }
        }
    }

    private void process(Queue.Entry entry, String leaderPath) throws Exception {
        String orderPath = orderStore.orderPath(entry.orderId());

        Order initialOrder = ZkUtils.deserialize(zk.getData(orderPath, false, null), Order.class);

        String cartPath = cartStore.cartPath(initialOrder.clientId());

        String lockRoot = cartStore.lockRoot(initialOrder.clientId());

        try (Lock lock = Lock.acquire(zk, lockRoot)) {
            ensureLeadership(leaderPath);

            Stat orderStat = new Stat();

            Order order = ZkUtils.deserialize(zk.getData(orderPath, false, orderStat), Order.class);

            if (order.status() != Order.Status.PENDING) {
                throw new IllegalStateException("Queue contains a finalized order.");
            }

            Stat cartStat = new Stat();

            Cart cart = ZkUtils.deserialize(zk.getData(cartPath, false, cartStat), Cart.class);

            if (!order.id().toString().equals(cart.pendingOrderId()) || !order.items().equals(cart.items())) {
                throw new IllegalStateException("Order and frozen cart do not match.");
            }

            List<Op> inventoryUpdates = new ArrayList<>();
            List<Op> inventoryChecks = new ArrayList<>();

            String rejection = null;

            for (var item : order.items().entrySet()) {
                String productId = item.getKey();
                int quantity = item.getValue();

                Stat productStat = new Stat();

                Product product;

                try {
                    product = catalog.getProduct(productId, productStat);

                } catch (KeeperException.NoNodeException e) {
                    rejection = "Product not found: " + productId;
                    break;
                }

                inventoryChecks.add(
                    Op.check(catalog.productPath(productId), productStat.getVersion()));

                if (product.stock() < quantity) {
                    rejection = "Insufficient stock for product: " + productId;
                    break;
                }

                Product updated = new Product(product.id(), product.name(), product.priceCents(), product.stock() - quantity);

                inventoryUpdates.add(Op.setData(catalog.productPath(productId), ZkUtils.serialize(updated), productStat.getVersion()));
            }

            boolean completed = rejection == null;

            Order result = new Order(
                order.id(),
                order.clientId(),
                order.items(),
                completed
                    ? Order.Status.COMPLETED
                    : Order.Status.REJECTED,
                completed
                    ? "Purchase completed."
                    : rejection
            );

            Cart updatedCart = completed ? new Cart() : new Cart(cart.items(), null);

            List<Op> transaction = new ArrayList<>();

            transaction.add(Op.check(leaderPath, 0));

            transaction.add(Op.check(lock.path(), 0));

            if (completed) {
                transaction.addAll(inventoryUpdates);
            } else {
                transaction.addAll(inventoryChecks);
            }

            transaction.add(Op.setData(orderPath, ZkUtils.serialize(result), orderStat.getVersion()));

            transaction.add(Op.setData(cartPath, ZkUtils.serialize(updatedCart), cartStat.getVersion()));

            transaction.add(queue.removeOp(entry));

            ensureLeadership(leaderPath);

            zk.multi(transaction);

            System.out.println("[PROCESSOR] Order " + order.id() + ": " + result.status());
        }
    }
}
