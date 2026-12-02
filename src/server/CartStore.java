package server;

import shared.Cart;
import java.util.UUID;

import org.apache.zookeeper.ZooKeeper;

public class CartStore {
    private final ZooKeeper zk;

    private static final String CARTS = "/ce_shop/carts";

    public CartStore(ZooKeeper zk) {
        this.zk = zk;
    }

    public void initialize() throws Exception {
        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);

        ZkUtils.createIfAbsent(zk, CARTS, new byte[0]);
    }

    private String cartPath(UUID clientId) {
        return CARTS + "/" + clientId;
    }

    public void createCart(UUID clientId) throws Exception {
        Cart cart = new Cart();

        ZkUtils.createIfAbsent(zk, cartPath(clientId), ZkUtils.serialize(cart));
    }

    public Cart getCart(UUID clientId) throws Exception {
        byte[] data = zk.getData(cartPath(clientId), false, null);

        return ZkUtils.deserialize(data, Cart.class);
    }
}
