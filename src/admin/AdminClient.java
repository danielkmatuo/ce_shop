package admin;

import shared.Product;
import shared.ServerDirectory;
import shared.ShopAdmin;

import org.apache.zookeeper.Watcher;
import org.apache.zookeeper.ZooKeeper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Console de ADMINISTRACAO da loja (papel separado do cliente comprador).
 * Descobre os servidores pelo ZooKeeper e usa a interface RMI ShopAdmin.
 *
 * Uso: admin.bat localhost:2181
 */
public class AdminClient {
    private static String formatPrice(long cents) {
        return String.format("R$ %d.%02d", cents / 100, cents % 100);
    }

    private static ShopAdmin connect(ZooKeeper zk) throws Exception {
        List<ServerDirectory.Endpoint> endpoints = ServerDirectory.discover(zk);

        Collections.shuffle(endpoints);

        for (ServerDirectory.Endpoint endpoint : endpoints) {
            try {
                ShopAdmin admin = (ShopAdmin) LocateRegistry.getRegistry(endpoint.host(), endpoint.port()).lookup("ShopAdmin");

                admin.listProducts(); // testa a conexao

                System.out.println("Conectado ao servidor: " + endpoint.host() + ":" + endpoint.port());

                return admin;
            } catch (Exception e) {
                System.out.println("Servidor indisponivel: " + endpoint.host() + ":" + endpoint.port()
                    + " (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")");
            }
        }

        throw new IllegalStateException("Nenhum servidor disponivel. Os servidores foram reiniciados depois da ultima atualizacao do codigo?");
    }

    private static void printHelp() {
        System.out.println();
        System.out.println("Comandos de administracao:");
        System.out.println();
        System.out.println("  LIST              Lista produtos e estoque");
        System.out.println("  RESTOCK <id> <n>  Repoe n unidades do produto");
        System.out.println("  SERVERS           Lista servidores registrados no ZooKeeper");
        System.out.println("  HELP              Mostra comandos disponiveis");
        System.out.println("  EXIT              Encerra o admin");
        System.out.println();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            System.out.println("Modo de uso: admin.bat <zkAddress>   (ex.: admin.bat localhost:2181)");
            return;
        }

        CountDownLatch connected = new CountDownLatch(1);

        try (ZooKeeper zk = new ZooKeeper(args[0], 3000, event -> {
            if (event.getState() == Watcher.Event.KeeperState.SyncConnected) {
                connected.countDown();
            }
        })) {
            if (!connected.await(10, TimeUnit.SECONDS)) {
                System.out.println("Nao foi possivel conectar ao ZooKeeper em " + args[0]);
                return;
            }

            ShopAdmin admin = connect(zk);

            printHelp();

            BufferedReader in = new BufferedReader(new InputStreamReader(System.in));

            while (true) {
                System.out.print("ADMIN$ ");

                String line = in.readLine();

                if (line == null) {
                    return;
                }

                String[] parts = line.trim().split("\\s+");

                if (parts[0].isEmpty()) {
                    continue;
                }

                try {
                    switch (parts[0].toUpperCase()) {
                        case "LIST": {
                            System.out.printf("%n%-6s %-20s %15s %8s%n", "ID", "PRODUTO", "PRECO", "ESTOQUE");

                            for (Product p : admin.listProducts()) {
                                System.out.printf("%-6s %-20s %15s %8d%n", p.id(), p.name(), formatPrice(p.priceCents()), p.stock());
                            }

                            System.out.println();
                            break;
                        }

                        case "RESTOCK": {
                            if (parts.length != 3) {
                                System.out.println("Modo de uso: RESTOCK <id> <quantidade>");
                                break;
                            }

                            int quantity;

                            try {
                                quantity = Integer.parseInt(parts[2]);
                            } catch (NumberFormatException e) {
                                System.out.println("Quantidade invalida.");
                                break;
                            }

                            System.out.println("Repondo estoque (aguardando o lock do produto " + parts[1] + ")...");
                            System.out.println(admin.restock(parts[1], quantity));
                            break;
                        }

                        case "SERVERS": {
                            for (ServerDirectory.Endpoint e : ServerDirectory.discover(zk)) {
                                System.out.println("  " + e.host() + ":" + e.port());
                            }
                            break;
                        }

                        case "HELP":
                            printHelp();
                            break;

                        case "EXIT":
                            return;

                        default:
                            System.out.println("Comando desconhecido. Use HELP.");
                    }
                } catch (RemoteException e) {
                    System.out.println("Servidor indisponivel, reconectando...");
                    admin = connect(zk);
                }
            }
        }
    }
}
