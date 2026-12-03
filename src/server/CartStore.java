package server;

import shared.Cart;

import java.util.UUID;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

import org.apache.zookeeper.Op;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.data.Stat;
import org.apache.zookeeper.ZooKeeper;

public class CartStore {
    private final ZooKeeper zk;

    private static final String CARTS = "/ce_shop/carts";
    private static final String LOCKS = "/ce_shop/locks/carts";

    public CartStore(ZooKeeper zk) {
        this.zk = zk;
    }

    public void initialize() throws Exception {
        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);

        ZkUtils.createIfAbsent(zk, CARTS, new byte[0]);

        ZkUtils.createIfAbsent(zk, "/ce_shop/locks", new byte[0]);

        ZkUtils.createIfAbsent(zk, LOCKS, new byte[0]);
    }

    String cartPath(UUID clientId) {
        return CARTS + "/" + clientId;
    }

    String lockRoot(UUID clientId) {
        return LOCKS + "/" + clientId;
    }

    public void createCart(UUID clientId) throws Exception {
        Cart cart = new Cart();

        ZkUtils.createIfAbsent(zk, cartPath(clientId), ZkUtils.serialize(cart));
    }

    public Cart getCart(UUID clientId) throws Exception {
        byte[] data = zk.getData(cartPath(clientId), false, null);

        return ZkUtils.deserialize(data, Cart.class);
    }

    public String changeQuantity(UUID clientId, String productId, int delta) throws Exception {
        if (delta != 1 && delta != -1) {
            throw new IllegalArgumentException("Invalid quantity delta.");
        }

        String path = cartPath(clientId);
        String lockRoot = lockRoot(clientId);

        try (Lock lock = Lock.acquire(zk, lockRoot)) {
            while (true) {
                Stat stat = new Stat();

                byte[] data = zk.getData(path, false, stat);

                Cart cart = ZkUtils.deserialize(data, Cart.class);

                if (cart.pendingOrderId() != null) {
                    return "Your cart has a pending order.";
                }

                Map<String, Integer> items = new HashMap<>(cart.items());

                int current = items.getOrDefault(productId, 0);

                if (delta == -1 && current == 0) {
                    return "Product is not in your cart.";
                }

                if (delta == 1 &&
                    current == Integer.MAX_VALUE) {

                    return "Maximum quantity reached.";
                }

                int quantity = current + delta;

                if (quantity == 0) {
                    items.remove(productId);
                } else {
                    items.put(productId, quantity);
                }

                Cart updated = new Cart(items, cart.pendingOrderId());

                try {
                    zk.multi(List.of(Op.check(lock.path(), 0), Op.setData(path, ZkUtils.serialize(updated), stat.getVersion())));

                    return delta > 0 ? "Product added." : "Product removed.";
                } catch (KeeperException.BadVersionException e) {
                    // Conflicting version: read and retry.
                }
            }
        }
    }
}
