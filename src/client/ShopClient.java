package client;

import java.io.*;
import java.net.*;

public class ShopClient {
    public static void main(String args[]) throws Exception {
        String hostname = args[0];
        int port = Integer.parseInt(args[1]);

        try (
                Socket s = new Socket(hostname, port);
                DataOutputStream writer = new DataOutputStream(s.getOutputStream());
                BufferedReader reader = new BufferedReader(new InputStreamReader(s.getInputStream()))
        ) {
            BufferedReader userInput = new BufferedReader(new InputStreamReader(System.in));
            String sentence;

            System.out.print("CLIENT$ ");
            sentence = userInput.readLine().toUpperCase();

            while (sentence != null && !sentence.equals("EXIT")) {
                writer.writeBytes(sentence + "\n");
                String response = reader.readLine();

                if (response == null) {
                    System.out.println("Server disconnected");
                    break;
                }

                System.out.println("SERVER: " + response);
                System.out.print("CLIENT$ ");
                sentence = userInput.readLine().toUpperCase();
            }

            writer.writeBytes("EXIT\n");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}
