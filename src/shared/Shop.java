package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

public interface Shop extends Remote {
    List<Product> listProducts() throws RemoteException;

    Product getProduct(String id) throws RemoteException;

    int registerClient() throws RemoteException;
}
