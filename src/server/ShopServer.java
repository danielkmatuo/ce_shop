package server;

import shared.Shop;
import shared.Product;
import shared.Cart;
import shared.CartSnapshot;
import shared.Order;
import shared.PurchaseException;
import shared.ServerDirectory;

import java.util.UUID;
import java.util.List;
import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.KeeperException;

import server.CartStore;
import server.ZkUtils;

import org.apache.zookeeper.Watcher;

public class ShopServer implements Shop {
    private final Catalog catalog;
    private final CartStore cartStore; 
    private final AtomicInteger nextClientNumber = new AtomicInteger(1);
    private final OrderStore orderStore;

    public ShopServer(Catalog catalog, CartStore cartStore, OrderStore orderStore) {
        this.catalog = catalog;
        this.cartStore = cartStore;
        this.orderStore = orderStore;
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
        if (id == null || !id.matches("[0-9]+")) {
            return null;
        }

        try {
            return catalog.getProduct(id);

        } catch (KeeperException.NoNodeException e) {
            return null;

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

    @Override
    public void connect(UUID clientId) throws RemoteException {
        try {
            cartStore.createCart(clientId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not initialize cart", e);
        }
    }

    @Override
    public CartSnapshot getCart(UUID clientId) throws RemoteException {
        try {
            Cart cart = cartStore.getCart(clientId);

            long totalCents = 0;

            for (var item : cart.items().entrySet()) {
                Product product = catalog.getProduct(item.getKey());

                totalCents += (long) product.priceCents() * item.getValue();
            }

            return new CartSnapshot(cart, totalCents);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not retrieve cart", e);
        }
    }

    @Override
    public String addToCart(UUID clientId, String productId) throws RemoteException {
        return changeCart(clientId, productId, 1);
    }

    @Override
    public String removeFromCart(UUID clientId, String productId) throws RemoteException {
        return changeCart(clientId, productId, -1);
    }

    @Override
    public Order buy(UUID clientId, UUID orderId) throws RemoteException, PurchaseException {
        try {
            return orderStore.submit(clientId, orderId);
        } catch (PurchaseException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not submit order", e);
        }
    }

    @Override
    public Order getOrderStatus(UUID clientId, UUID orderId) throws RemoteException, PurchaseException {
        try {
            return orderStore.getOrderStatus(clientId, orderId);
        } catch (PurchaseException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not retrieve order", e);
        }
    }

    private String changeCart(UUID clientId, String productId, int delta) throws RemoteException {
        if (clientId == null) {
            return "Invalid client ID.";
        }

        if (getProduct(productId) == null) {
            return "Product not found.";
        }

        try {
            return cartStore.changeQuantity(clientId, productId, delta);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrupted", e);
        } catch (Exception e) {
            throw new RemoteException("Could not modify cart", e);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            System.out.println("Usage: ShopServer <zkAddress> " + "<rmiPort> [barrierSize]");

            return;
        }

        String zkAddress = args[0];
        int rmiPort = Integer.parseInt(args[1]);

        int barrierSize = args.length == 3 ? Integer.parseInt(args[2]) : 1;

        if (barrierSize <= 0) {
            throw new IllegalArgumentException("Barrier size must be positive.");
        }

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

            CartStore cartStore = new CartStore(zk);
            cartStore.initialize();

            Queue queue = new Queue(zk);
            queue.initialize();

            OrderStore orderStore = new OrderStore(zk, cartStore, queue);
            orderStore.initialize();

            OrderProcessor processor = new OrderProcessor(zk, catalog, cartStore, orderStore, queue);

            LeaderElection election = new LeaderElection(zk, rmiPort);
            election.initialize();

            Barrier barrier = new Barrier(zk, barrierSize);
            barrier.initialize();
            barrier.enter();

            ShopServer server = new ShopServer(catalog, cartStore, orderStore);

            Shop stub = (Shop) UnicastRemoteObject.exportObject(server, 0);

            Registry registry = LocateRegistry.createRegistry(rmiPort);

            registry.rebind("Shop", stub);

            String host = System.getProperty("java.rmi.server.hostname", "localhost");
            ServerDirectory.register(zk, host, rmiPort);

            Thread electionThread = new Thread(() -> {
                try {
                    election.run(processor);
                } catch (Exception e) {
                    System.err.println("[ELECTION] Election worker failed.");

                    e.printStackTrace();

                    // Fail-stop policy: do not leave a server
                    // running with uncertain election state.
                    System.exit(1);
                }

            }, "leader-election");

            electionThread.start();

            System.out.println("Shop server ready at port " + rmiPort);

        } catch (Exception e) {
            zk.close();
            throw e;
        }
    }
}
