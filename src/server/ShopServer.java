package server;

import shared.Shop;
import shared.Product;

import java.util.List;
import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.Watcher;

public class ShopServer implements Shop {

    private final Catalog catalog;
    private final AtomicInteger nextClientNumber = new AtomicInteger(1);

    public ShopServer(Catalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public List<Product> listProducts() throws RemoteException {
        try {
            return catalog.listProducts();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not retrieve products", e);
        }
    }

    @Override
    public Product getProduct(String id) throws RemoteException {
        try {
            return catalog.getProduct(id);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not retrieve product", e);
        }
    }

    @Override
    public int registerClient() throws RemoteException {
        return nextClientNumber.getAndIncrement();
    }

    public static void main(String[] args) throws Exception {
        String zkAddress = args[0];
        int rmiPort = Integer.parseInt(args[1]);

        CountDownLatch connected = new CountDownLatch(1);

        ZooKeeper zk = new ZooKeeper(
            zkAddress,
            3000,
            event -> {
                if (event.getState() == Watcher.Event.KeeperState.SyncConnected) {
                    connected.countDown();
                }
            }
        );

        try {
            if (!connected.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Could not connect to ZooKeeper");
            }

            Catalog catalog = new Catalog(zk);
            catalog.initialize();

            ShopServer server = new ShopServer(catalog);

            Shop stub = (Shop) UnicastRemoteObject.exportObject(server, 0);

            Registry registry = LocateRegistry.createRegistry(rmiPort);

            registry.rebind("Shop", stub);

            System.out.println("Shop server ready at port " + rmiPort);

        } catch (Exception e) {
            zk.close();
            throw e;
        }
    }
}
