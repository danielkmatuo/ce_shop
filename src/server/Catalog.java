package server;

import shared.Product;
import java.io.*;
import java.util.*;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.Op;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

import server.ZkUtils;

public class Catalog {
    private final ZooKeeper zk;

    private static final String ROOT = "/ce_shop";
    private static final String PRODUCTS = ROOT + "/products";
    private static final String PRODUCT_LOCKS = ROOT + "/locks/products";

    public Catalog(ZooKeeper zk) {
        this.zk = zk;
    }

    public void initialize() throws KeeperException, InterruptedException, IOException {
        ZkUtils.createIfAbsent(zk, ROOT, new byte[0]);
        ZkUtils.createIfAbsent(zk, PRODUCTS, new byte[0]);
        ZkUtils.createIfAbsent(zk, ROOT + "/locks", new byte[0]);
        ZkUtils.createIfAbsent(zk, PRODUCT_LOCKS, new byte[0]);

        List<Product> initialProducts = List.of(
            new Product("001", "Mouse", 8000, 20),
            new Product("002", "Monitor", 90000, 5),
            new Product("003", "Teclado mecanico", 20000, 17),
            new Product("004", "Teclado de membrana", 13000, 13),
            new Product("005", "CPU Intel", 500000, 3),
            new Product("006", "CPU AMD", 300000, 7),
            new Product("007", "RAM DDR4", 35000, 1),
            new Product("008", "RAM DDR3", 15000, 2)
        );

        for (Product p : initialProducts) {
            ZkUtils.createIfAbsent(zk, PRODUCTS + "/" + p.id(), ZkUtils.serialize(p));
        }
    }

    /** Raiz do lock de estoque de um produto (disputado por RESTOCK e pelo lider). */
    String lockRoot(String id) {
        return PRODUCT_LOCKS + "/" + id;
    }

    /**
     * Repoe estoque de um produto. Usa o MESMO lock que o lider usa ao vender,
     * entao uma reposicao e uma venda do mesmo produto nunca se intercalam.
     */
    public String restock(String id, int quantity) throws Exception {
        if (quantity <= 0) {
            return "Quantidade deve ser positiva.";
        }

        try (Lock lock = Lock.acquire(zk, lockRoot(id))) {
            while (true) {
                Stat stat = new Stat();
                Product product;

                try {
                    product = getProduct(id, stat);
                } catch (KeeperException.NoNodeException e) {
                    return "Produto nao encontrado.";
                }

                ZkUtils.demoPause("RESTOCK " + id);

                long newStock = (long) product.stock() + quantity;

                if (newStock > Integer.MAX_VALUE) {
                    return "Estoque maximo excedido.";
                }

                Product updated = new Product(product.id(), product.name(), product.priceCents(), (int) newStock);

                try {
                    zk.multi(List.of(
                        Op.check(lock.path(), 0),
                        Op.setData(productPath(id), ZkUtils.serialize(updated), stat.getVersion())
                    ));

                    System.out.printf("[RESTOCK] Produto %s: %d -> %d%n", id, product.stock(), updated.stock());

                    return "Estoque de " + product.name() + " reposto: " + product.stock() + " -> " + updated.stock() + ".";
                } catch (KeeperException.BadVersionException e) {
                    // estoque mudou entre a leitura e a escrita: tenta de novo
                }
            }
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
