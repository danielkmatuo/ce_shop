package server;

import shared.Product;
import java.io.*;
import java.util.*;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;

public class Catalog {
    private final ZooKeeper zk;

    private static final String ROOT = "/ce_shop";
    private static final String PRODUCTS = ROOT + "/products";

    public Catalog(ZooKeeper zk) {
        this.zk = zk;
    }

    private byte[] serialize(Product product) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(product);
        }

        return bytes.toByteArray();
    }

    private Product deserialize(byte[] data) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data))) {
            return (Product) in.readObject();
        }
    }

    private void createIfAbsent(String path, byte[] data) throws KeeperException, InterruptedException {
        try {
            zk.create(
                path,
                data,
                Ids.OPEN_ACL_UNSAFE,
                CreateMode.PERSISTENT
            );
        } catch (KeeperException.NodeExistsException e) {
            // Another server already created this node.
        }
    }

    public void initialize() throws KeeperException, InterruptedException, IOException {
        createIfAbsent(ROOT, new byte[0]);
        createIfAbsent(PRODUCTS, new byte[0]);

        List<Product> initialProducts = List.of(
            new Product("001", "Keyboard", 15000, 10),
            new Product("002", "Mouse", 8000, 20),
            new Product("003", "Monitor", 90000, 5)
        );

        for (Product p : initialProducts) {
            createIfAbsent(PRODUCTS + "/" + p.id(), serialize(p));
        }
    }

    public Product getProduct(String id) throws KeeperException, InterruptedException, IOException, ClassNotFoundException {
        byte[] data = zk.getData(PRODUCTS + "/" + id, false, null);

        return deserialize(data);
    }
    public List<Product> listProducts() throws KeeperException, InterruptedException, IOException, ClassNotFoundException {
        List<Product> products = new ArrayList<>();

        List<String> ids = zk.getChildren(PRODUCTS, false);
        Collections.sort(ids);

        for (String id : ids) {
            products.add(getProduct(id));
        }

        return products;
    }
}
