package client;

import shared.CartSnapshot;
import shared.Shop;
import shared.Product;
import shared.Order;
import shared.PurchaseException;
import shared.ServerDirectory;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.Watcher;
import java.io.BufferedReader;
import java.io.InputStreamReader;

import java.rmi.RemoteException;
import java.rmi.registry.Registry;
import java.rmi.registry.LocateRegistry;
import java.rmi.NotBoundException;

import java.util.List;
import java.util.UUID;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class ShopClient {
    private record Connection(Shop shop, int clientNumber) {}

    private static Connection connect(ZooKeeper zk, UUID clientId) throws Exception {

        for (int attempt = 0; attempt < 3; attempt++) {
            List<ServerDirectory.Endpoint> endpoints = ServerDirectory.discover(zk);

            Collections.shuffle(endpoints);

            for (var endpoint : endpoints) {
                try {
                    Registry registry = LocateRegistry.getRegistry(endpoint.host(), endpoint.port());

                    Shop shop = (Shop) registry.lookup(endpoint.service());

                    shop.connect(clientId);

                    int number = shop.registerClient();

                    System.out.println("Connected to Shop Server: " + endpoint.host() + ":" + endpoint.port());

                    return new Connection(shop, number);

                } catch (RemoteException | NotBoundException e) {
                    System.out.println("Server unavailable: " + endpoint.host() + ":" + endpoint.port());
                }
            }

            if (attempt < 2) {
                Thread.sleep(1000);
            }
        }

        return null;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.out.println("Usage: ShopClient <zkAddress>");
            return;
        }

        CountDownLatch connected = new CountDownLatch(1);

        try (ZooKeeper zk = new ZooKeeper(args[0], 3000,
            event -> {
                if (event.getState() ==
                    Watcher.Event.KeeperState.SyncConnected) {
                    connected.countDown();
                }
            }
        )) {
            if (!connected.await(10, TimeUnit.SECONDS)) {
                System.out.println("Could not connect to ZooKeeper.");
                return;
            }

            runClient(zk);
        }
    }

    private static void runClient(ZooKeeper zk) throws Exception {
        UUID clientId = UUID.randomUUID();

        Connection connection = connect(zk, clientId);

        if (connection == null) {
            System.out.println("No shop servers available.");
            return;
        }
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in));

        System.out.println("Commands: LIST, GET <id>, CART, ADD <id>, REMOVE <id>, BUY, STATUS <orderId>, EXIT");

        UUID retryOrderId = null;

        while (true) {
            String clientName = connection == null ? "CLIENT (disconnected)" : "CLIENT " + connection.clientNumber();
            System.out.print(clientName + "$ ");

            String command = input.readLine();

            if (command == null) {
                break;
            }

            if (command.isBlank()) {
                continue;
            }

            String[] parts = command.trim().split("\\s+");

            try {
                if (parts[0].equalsIgnoreCase("EXIT")) {
                    return;
                }

                if (connection == null) {
                    connection = connect(zk, clientId);

                    if (connection == null) {
                        System.out.println("No shop servers available.");
                        continue;
                    }
                }

                Shop shop = connection.shop();

                switch (parts[0].toUpperCase()) {

                    case "LIST":
                        List<Product> products = shop.listProducts();

                        for (Product p : products) {
                            System.out.println(p);
                        }

                        break;

                    case "GET":
                        if (parts.length != 2) {
                            System.out.println("Usage: GET <id>");
                            break;
                        }

                        Product product = shop.getProduct(parts[1]);

                        if (product == null) {
                            System.out.println("Product not found: " + parts[1]);
                        } else {
                            System.out.println(product);
                        }

                        break;

                    case "CART":
                        CartSnapshot snapshot = shop.getCart(clientId);

                        if (snapshot.cart().pendingOrderId() != null) {
                            System.out.println("Pending order: " + snapshot.cart().pendingOrderId());
                        }

                        if (snapshot.cart().items().isEmpty()) {
                            System.out.println("Your cart is empty.");
                            break;
                        }

                        for (var item : snapshot.cart().items().entrySet()) {
                            System.out.printf("%s x%d%n", item.getKey(), item.getValue());
                        }

                        System.out.printf(
                            "Total: R$ %d.%02d%n", snapshot.totalCents() / 100, snapshot.totalCents() % 100);

                        break;

                    case "ADD":
                        if (parts.length != 2) {
                            System.out.println("Usage: ADD <id>");
                            break;
                        }

                        System.out.println(shop.addToCart(clientId, parts[1]));

                        break;

                    case "REMOVE":
                        if (parts.length != 2) {
                            System.out.println("Usage: REMOVE <id>");
                            break;
                        }

                        System.out.println(shop.removeFromCart(clientId, parts[1]));

                        break;

                    case "BUY": {
                        if (parts.length != 1) {
                            System.out.println("Usage: BUY");
                            break;
                        }

                        if (retryOrderId == null) {
                            retryOrderId = UUID.randomUUID();
                        }

                        System.out.println("Submitting order: " + retryOrderId);

                        try {
                            Order order = shop.buy(clientId, retryOrderId);

                            System.out.println("Order ID: " + order.id());

                            System.out.println("Status: " + order.status());

                            System.out.println(order.message());

                            retryOrderId = null;
                        } catch (PurchaseException e) {
                            System.out.println(e.getMessage());

                            retryOrderId = null;
                        } catch (RemoteException e) {
                            connection = null;

                            System.out.println("Could not confirm order submission.");
                            System.out.println("Use BUY again to retry the same order.");
                        }

                        break;
                    }

                    case "STATUS": {
                        if (parts.length != 2) {
                            System.out.println("Usage: STATUS <orderId>");
                            break;
                        }

                        UUID orderId;

                        try {
                            orderId = UUID.fromString(parts[1]);
                        } catch (IllegalArgumentException e) {
                            System.out.println("Invalid order ID.");
                            break;
                        }

                        try {
                            Order order = shop.getOrderStatus(clientId, orderId);

                            if (order == null) {
                                System.out.println("Order not found.");
                                break;
                            }

                            System.out.println("Order ID: " + order.id());
                            System.out.println("Status: " + order.status());
                            System.out.println(order.message());
                        } catch (PurchaseException e) {
                            System.out.println(e.getMessage());
                        }

                        break;
                    }

                    case "EXIT":
                        return;

                    default:
                        System.out.println("Unknown command.");
                }

            } catch (RemoteException e) {
                System.out.println("Request failed: " + e.getMessage());

                connection = null;

                System.out.println("Will reconnect on the next command. " + "Check your cart before retrying a modification.");
            }
        }
    }
}
