package client;

import shared.Shop;
import shared.Product;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.rmi.registry.Registry;
import java.rmi.registry.LocateRegistry;
import java.util.List;

public class ShopClient {

    public static void main(String[] args) throws Exception {

        String hostname = args[0];
        int port = Integer.parseInt(args[1]);

        Registry registry =
            LocateRegistry.getRegistry(hostname, port);

        Shop shop = (Shop) registry.lookup("Shop");

        int clientNumber = shop.registerClient();
        String clientName = "CLIENT " + clientNumber;

        BufferedReader input = new BufferedReader(
            new InputStreamReader(System.in)
        );

        System.out.println("Connected to Shop Server.");
        System.out.println("Commands: LIST, GET <id>, EXIT");

        while (true) {
            System.out.print(clientName + "$ ");
            String command = input.readLine();

            if (command == null) {
                break;
            }

            String[] parts = command.trim().split("\\s+");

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

                    System.out.println(shop.getProduct(parts[1]));
                    break;

                case "EXIT":
                    return;

                default:
                    System.out.println("Unknown command.");
            }
        }
    }
}
