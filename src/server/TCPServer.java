package server;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;

public class TCPServer extends Thread {
    Socket client;

    public TCPServer(Socket client) {
        this.client = client;
    }

    //Business logic
    @Override
    public void run() {
        try(
            BufferedReader br = new BufferedReader(new InputStreamReader(client.getInputStream()));
            DataOutputStream out = new DataOutputStream(client.getOutputStream());
        ) {
            //TODO: Escrever a logica em ClientHandler.java e colocar aqui 
        } catch (IOException e) {
            e.printStackTrace();
        } 
    }

    //Starts the server and runs the business logic
    public static void main(String args[]) {
        int serverPort = Integer.parseInt(args[0]);

        try(ServerSocket server = new ServerSocket(serverPort)) {
            while (true) {
                System.out.println("Waiting for connection at port " + serverPort + ".");
                Socket c = server.accept();

                System.out.println(
                        "Connection established from " + 
                        c.getInetAddress().getHostAddress() + 
                        ", local port: " + c.getLocalPort() + 
                        ", remote port: " + c.getPort() + "."
                    );
                TCPServer worker = new TCPServer(c);

                worker.start();
            }
        } catch (IOException e) {
            e.printStackTrace();
        } 
    }
}
