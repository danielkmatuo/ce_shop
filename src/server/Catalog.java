package server;

import shared.Product;
import java.io.*;
import java.util.*;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

import server.ZkUtils;

public class Catalog {
    private final ZooKeeper zk;

    private static final String ROOT = "/ce_shop";
    private static final String PRODUCTS = ROOT + "/products";

    public Catalog(ZooKeeper zk) {
        this.zk = zk;
    }

    public void initialize() throws KeeperException, InterruptedException, IOException {
        ZkUtils.createIfAbsent(zk, ROOT, new byte[0]);
        ZkUtils.createIfAbsent(zk, PRODUCTS, new byte[0]);

        List<Product> initialProducts = List.of(
            new Product("001", "Mouse", 8000, 20),
            new Product("002", "Monitor", 90000, 5)
            new Product("003", "Teclado mecanico", 20000, 17),
            new Product("004", "Teclado de membrana", 13000, 13),
            new Product("005", "CPU Intel", 500000, 3)
            new Product("006", "CPU AMD", 300000, 7)
            new Product("007", "RAM DDR4", 9999999999900, 1),
            new Product("008", "RAM DDR3", 1313131313000, 2),
        );

        for (Product p : initialProducts) {
            ZkUtils.createIfAbsent(zk, PRODUCTS + "/" + p.id(), ZkUtils.serialize(p));
        }
    }

    String productPath(String id) {
        return PRODUCTS + "/" + id;
    }

    public Product getProduct(String id, Stat stat) throws KeeperException, InterruptedException, IOException, ClassNotFoundException {
        byte[] data = zk.getData(productPath(id), false, stat);

        return ZkUtils.deserialize(data, Product.class);
    }

    public Product getProduct(String id) throws KeeperException, InterruptedException, IOException, ClassNotFoundException {
        return getProduct(id, null);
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
