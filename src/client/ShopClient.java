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
import java.util.TreeMap;
import java.util.Locale;

public class ShopClient {
    private record Connection(Shop shop, int clientNumber) {}

    private static String formatPrice(long cents) {
        return String.format("R$ %d.%02d", cents / 100, cents % 100);
    }

    private static void printProducts(List<Product> products) {
        System.out.println();

        System.out.printf("%-6s %-20s %15s %8s%n", "ID", "PRODUTO", "PRECO", "ESTOQUE");

        System.out.println("-".repeat(52));

        for (Product product : products) {
            System.out.printf(
                "%-6s %-20s %15s %8d%n",
                product.id(),
                product.name(),
                formatPrice(product.priceCents()),
                product.stock()
            );
        }

        System.out.println("-".repeat(52));

        System.out.println(products.size() + " produtos no catalogo.");

        System.out.println();
    }

    private static void printCart(Shop shop, CartSnapshot snapshot) throws RemoteException {
        if (snapshot.cart().pendingOrderId() != null) {
            System.out.println("Pedido pendente: " + snapshot.cart().pendingOrderId());
        }

        if (snapshot.cart().items().isEmpty()) {
            System.out.println("Carrinho vazio.");
            return;
        }

        System.out.println();

        System.out.printf("%-16s %-20s %15s%n", "ITEM", "PRODUTO", "SUBTOTAL");

        System.out.println("-".repeat(53));

        var items = new TreeMap<>(
            snapshot.cart().items()
        );

        for (var item : items.entrySet()) {
            Product product = shop.getProduct(item.getKey());

            String description = item.getKey() + " x" + item.getValue();

            if (product == null) {
                System.out.printf("%-16s %-20s %15s%n", description, "Indisponivel", "-");

                continue;
            }

            long subtotal = (long) product.priceCents() * item.getValue();

            System.out.printf(
                "%-16s %-20s %15s%n",
                description,
                product.name(),
                formatPrice(subtotal)
            );
        }

        System.out.println("-".repeat(53));

        System.out.println("Total: " + formatPrice(snapshot.totalCents()));

        System.out.println();
    }

    private static void printOrder(Order order) {
        System.out.println();
        System.out.println("-".repeat(48));

        System.out.println("orderID: " + order.id());
        System.out.println("Status: " + order.status());
        System.out.println(order.message());

        if (order.status() == Order.Status.PENDING) {
            System.out.println("Verifique o estado com: STATUS " + order.id());
        }

        System.out.println("-".repeat(48));
        System.out.println();
    }

    private static void printHelp() {
        System.out.println();
        System.out.println("Comandos:");
        System.out.println();

        System.out.println("  LIST              Lista produtos");
        System.out.println("  GET <id>          Mostra detalhes do produto");
        System.out.println("  CART              Mostra carrinho");
        System.out.println("  ADD <id>          Adiciona produto");
        System.out.println("  REMOVE <id>       Remove produto");
        System.out.println("  BUY               Envia compra");
        System.out.println("  STATUS <orderId>  Verifica status da compra");
        System.out.println("  HELP              Mostra comandos disponiveis");
        System.out.println("  EXIT              Encerra client");

        System.out.println();
    }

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

                    System.out.println("Conectado ao servidor: " + endpoint.host() + ":" + endpoint.port());

                    return new Connection(shop, number);

                } catch (RemoteException | NotBoundException e) {
                    System.out.println("Servidor indisponivel: " + endpoint.host() + ":" + endpoint.port());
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
            System.out.println("Modo de uso: ShopClient <zkAddress>");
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
                System.out.println("Nao foi possivel se conectar ao ZooKeeper.");
                return;
            }

            runClient(zk);
        }
    }

    private static void runClient(ZooKeeper zk) throws Exception {
        UUID clientId = UUID.randomUUID();

        Connection connection = connect(zk, clientId);

        if (connection == null) {
            System.out.println("Nenhum servidor disponivel.");
            return;
        }
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in));

        System.out.println("Digite HELP para ver comandos disponiveis.");

        UUID retryOrderId = null;

        while (true) {
            String clientName = connection == null ? "CLIENT (desconectado)" : "CLIENT " + connection.clientNumber();
            System.out.print(clientName + "$ ");

            String command = input.readLine();

            if (command == null) {
                break;
            }

            if (command.isBlank()) {
                continue;
            }

            String[] parts = command.trim().split("\\s+");
            String action = parts[0].toUpperCase(Locale.ROOT);

            if (action.equals("EXIT")) {
                return;
            }

            if (action.equals("HELP")) {
                printHelp();
                continue;
            }

            try {
                if (parts[0].equalsIgnoreCase("EXIT")) {
                    return;
                }

                if (connection == null) {
                    connection = connect(zk, clientId);

                    if (connection == null) {
                        System.out.println("Nenhum servidor disponivel");
                        continue;
                    }
                }

                Shop shop = connection.shop();

                switch (action) {
                    case "LIST":
                        printProducts(shop.listProducts());
                        break;

                    case "GET":
                        if (parts.length != 2) {
                            System.out.println("Modo de uso: GET <id>");
                            break;
                        }

                        Product product = shop.getProduct(parts[1]);

                        if (product == null) {
                            System.out.println("Produto nao encontrado: " + parts[1]);
                        } else {
                            printProducts(List.of(product));
                        }

                        break;

                    case "CART":
                        printCart(shop, shop.getCart(clientId));
                        break;

                    case "ADD":
                        if (parts.length != 2) {
                            System.out.println("Modo de uso: ADD <id>");
                            break;
                        }

                        System.out.println(shop.addToCart(clientId, parts[1]));

                        break;

                    case "REMOVE":
                        if (parts.length != 2) {
                            System.out.println("Modo de uso: REMOVE <id>");
                            break;
                        }

                        System.out.println(shop.removeFromCart(clientId, parts[1]));

                        break;

                    case "BUY": {
                        if (parts.length != 1) {
                            System.out.println("Modo de uso: BUY");
                            break;
                        }

                        if (retryOrderId == null) {
                            retryOrderId = UUID.randomUUID();
                        }

                        System.out.println("Enviando pedido: " + retryOrderId);
                        printOrder(order);

                        try {
                            Order order = shop.buy(clientId, retryOrderId);

                            System.out.println("orderID: " + order.id());

                            System.out.println("Status: " + order.status());

                            System.out.println(order.message());

                            retryOrderId = null;
                        } catch (PurchaseException e) {
                            System.out.println(e.getMessage());

                            retryOrderId = null;
                        } catch (RemoteException e) {
                            connection = null;

                            System.out.println("Nao foi possivel confirmar o envio do pedido.");
                            System.out.println("Use BUY para tentar novamente o mesmo pedido.");
                        }

                        break;
                    }

                    case "STATUS": {
                        if (parts.length != 2) {
                            System.out.println("Modo de uso: STATUS <orderId>");
                            break;
                        }

                        UUID orderId;

                        try {
                            orderId = UUID.fromString(parts[1]);
                        } catch (IllegalArgumentException e) {
                            System.out.println("orderID invalido.");
                            break;
                        }

                        try {
                            Order order = shop.getOrderStatus(clientId, orderId);

                            if (order == null) {
                                System.out.println("Pedido nao encontrado.");
                                break;
                            }

                            printOrder(order);
                        } catch (PurchaseException e) {
                            System.out.println(e.getMessage());
                        }

                        break;
                    }

                    case "EXIT":
                        return;

                    default:
                        System.out.println("Comando desconhecido.");
                }

            } catch (RemoteException e) {
                System.out.println("Request falhou: " + e.getMessage());

                connection = null;

                System.out.println("Reconexao acontecera no proximo comando. Cheque seu carrinho antes de tentar de novo uma modificacao.");
            }
        }
    }
}
