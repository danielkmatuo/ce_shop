package server;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;

public class TCPServer extends Thread {
    public static int serverPort = args[0];    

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
            //TODO: Write the ClientHandler class business logic and add it here 
        } catch (IOException e) {
            e.printStackTrace();
        } 
    }

    //Starts the server and runs the business logic
    public static void main(String args[]) {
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
        }
    }
}
