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
import java.rmi.Remote;
import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.registry.LocateRegistry;
import java.rmi.server.UnicastRemoteObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.ZooDefs.Ids;

import server.CartStore;
import server.ZkUtils;

import org.apache.zookeeper.Watcher;

public class ShopServer implements Shop {
    private final Catalog catalog;
    private final CartStore cartStore; 
    private final ZooKeeper zk;

    private static final String CLIENTS = "/ce_shop/clients";
    private final OrderStore orderStore;

    // Referencias estaticas: sem elas o objeto remoto e o Registry ficam so em
    // variaveis locais do main() e podem ser coletados pelo GC
    // (java.rmi.NoSuchObjectException: no such object in table).
    private static final List<Object> KEEP_ALIVE = new java.util.concurrent.CopyOnWriteArrayList<>();

    public ShopServer(ZooKeeper zk, Catalog catalog, CartStore cartStore, OrderStore orderStore) {
        this.zk = zk;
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
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel recuperar produtos", e);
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
            throw new RemoteException("Interrompido", e);

        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel recuperar carrinho", e);
        }
    }

    @Override
    public int registerClient() throws RemoteException {
        // Numero GLOBAL do cliente: um no sequencial do ZooKeeper, igual em todos os
        // servidores (antes cada servidor tinha seu proprio contador).
        try {
            String path = zk.create(CLIENTS + "/client-", new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT_SEQUENTIAL);

            return Integer.parseInt(path.substring(path.length() - 10)) + 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel registrar o cliente", e);
        }
    }

    @Override
    public void connect(UUID clientId) throws RemoteException {
        try {
            cartStore.createCart(clientId);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel inicializar carrinho", e);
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
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel recuperar carrinho", e);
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
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel enviar o pedido", e);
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
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel recuperar pedido", e);
        }
    }

    private String changeCart(UUID clientId, String productId, int delta) throws RemoteException {
        if (clientId == null) {
            return "ID do cliente invalido.";
        }

        if (getProduct(productId) == null) {
            return "Produto nao encontrado.";
        }

        try {
            return cartStore.changeQuantity(clientId, productId, delta);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel modificar o carrinho", e);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2 || args.length > 3) {
            System.out.println("Modo de uso: ShopServer <zkAddress> <rmiPort> [barrierSize]");

            return;
        }

        String zkAddress = args[0];
        int rmiPort = Integer.parseInt(args[1]);

        int barrierSize = args.length == 3 ? Integer.parseInt(args[2]) : 1;

        if (barrierSize <= 0) {
            throw new IllegalArgumentException("Tamanho da barreira deve ser positivo.");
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
                throw new IllegalStateException("Nao foi possivel se conectar ao ZooKeeper");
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

            ZkUtils.createIfAbsent(zk, CLIENTS, new byte[0]);

            ShopServer server = new ShopServer(zk, catalog, cartStore, orderStore);

            Shop stub = (Shop) UnicastRemoteObject.exportObject(server, 0);

            Registry registry = LocateRegistry.createRegistry(rmiPort);

            registry.rebind("Shop", stub);

            // Objeto RMI separado para o papel de administrador
            AdminService adminService = new AdminService(catalog);

            Remote adminStub = UnicastRemoteObject.exportObject(adminService, 0);

            registry.rebind("ShopAdmin", adminStub);

            KEEP_ALIVE.add(adminService);
            KEEP_ALIVE.add(adminStub);

            KEEP_ALIVE.add(server);
            KEEP_ALIVE.add(stub);
            KEEP_ALIVE.add(registry);

            String host = System.getProperty("java.rmi.server.hostname", "localhost");
            ServerDirectory.register(zk, host, rmiPort);

            Thread electionThread = new Thread(() -> {
                try {
                    election.run(processor);
                } catch (Exception e) {
                    System.err.printf("[ELECTION] Worker falhou no servidor %d.%n", rmiPort);

                    e.printStackTrace();

                    System.exit(1);
                }

            }, "leader-election");

            electionThread.start();

            System.out.println("[SERVER] Servidor inicializado no port " + rmiPort);

            if (ZkUtils.demoDelayMs() > 0) {
                System.out.println("[DEMO] Atraso de demonstracao ativo: " + ZkUtils.demoDelayMs() + " ms com o lock de estoque.");
            }

        } catch (Exception e) {
            zk.close();
            throw e;
        }
    }
}
