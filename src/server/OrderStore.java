package server;

import shared.Cart;
import shared.Order;
import shared.PurchaseException;

import java.util.UUID;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.Op;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

public final class OrderStore {
    private final ZooKeeper zk;
    private final CartStore cartStore;
    private final Queue queue;

    private static final String ORDERS = "/ce_shop/orders";

    public OrderStore(ZooKeeper zk, CartStore cartStore, Queue queue) {
        this.zk = zk;
        this.cartStore = cartStore;
        this.queue = queue;
    }

    public void initialize() throws KeeperException, InterruptedException {
        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);

        ZkUtils.createIfAbsent(zk, ORDERS, new byte[0]);
    }

    String orderPath(UUID orderId) {
        return ORDERS + "/" + orderId;
    }

    private void syncOrders() throws Exception {
        CompletableFuture<Integer> result = new CompletableFuture<>();

        zk.sync(ORDERS, (rc, path, ctx) -> result.complete(rc), null);

        int rc = result.get(10, TimeUnit.SECONDS);

        if (rc != KeeperException.Code.OK.intValue()) {
            throw KeeperException.create(KeeperException.Code.get(rc), ORDERS);
        }
    }

    private Order readOrder(UUID orderId) throws Exception {
        try {
            byte[] data = zk.getData(orderPath(orderId), false, null);

            return ZkUtils.deserialize(data, Order.class);
        } catch (KeeperException.NoNodeException e) {
            return null;
        }
    }

    public Order getOrderStatus(UUID clientId, UUID orderId) throws Exception {
        if (clientId == null || orderId == null) {
            throw new PurchaseException("Cliente invalido ou orderID invalido.");
        }

        syncOrders();

        Order order = readOrder(orderId);

        if (order == null ||
            !order.clientId().equals(clientId)) {

            return null;
        }

        return order;
    }

    public Order submit(UUID clientId, UUID orderId) throws Exception {
        if (clientId == null || orderId == null) {
            throw new PurchaseException("Cliente invalido ou orderID invalido.");
        }

        String cartPath = cartStore.cartPath(clientId);
        String orderPath = orderPath(orderId);

        try (Lock lock = Lock.acquire(zk, cartStore.lockRoot(clientId))) {
            while (true) {
                syncOrders();

                Order existing = readOrder(orderId);

                if (existing != null) {
                    if (!existing.clientId().equals(clientId)) {
                        throw new PurchaseException("orderID pertence a outro cliente.");
                    }

                    return existing;
                }

                Stat stat = new Stat();

                byte[] data;

                try {
                    data = zk.getData(cartPath, false, stat);
                } catch (KeeperException.NoNodeException e) {
                    throw new PurchaseException("Carrinho nao existe");
                }

                Cart cart = ZkUtils.deserialize(data, Cart.class);

                if (cart.pendingOrderId() != null) {
                    throw new PurchaseException("Seu carrinho ja tem um pedido pendente: " + cart.pendingOrderId());
                }

                if (cart.items().isEmpty()) {
                    throw new PurchaseException("Nao e possivel realizar compra com um carrinho vazio.");
                }

                Order order = new Order(orderId, clientId, cart.items());

                Cart frozen = new Cart(cart.items(), orderId.toString());

                try {
                    zk.multi(List.of(
                        Op.check(lock.path(), 0),
                        Op.create(
                            orderPath,
                            ZkUtils.serialize(order),
                            Ids.OPEN_ACL_UNSAFE,
                            CreateMode.PERSISTENT
                        ),
                        queue.enqueueOp(orderId),
                        Op.setData(
                            cartPath,
                            ZkUtils.serialize(frozen),
                            stat.getVersion()
                        )
                    ));

                    System.out.printf(
                        "[ORDER] Enviado: %s | Cliente: %s | Itens: %s%n",
                        orderId,
                        clientId,
                        order.items()
                    );

                    return order;
                } catch (KeeperException.NodeExistsException | KeeperException.BadVersionException e) {
                    // Conflicting submission or cart version.
                    // Read the current state and retry.
                }
            }
        }
    }

}
