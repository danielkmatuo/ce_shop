package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

public interface ShopAdmin extends Remote {
    List<Product> listProducts() throws RemoteException;

    String restock(String productId, int quantity) throws RemoteException;
}
