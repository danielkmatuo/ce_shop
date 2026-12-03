package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;
import java.util.UUID;

public interface Shop extends Remote {
    List<Product> listProducts() throws RemoteException;

    Product getProduct(String id) throws RemoteException;

    int registerClient() throws RemoteException;
    
    void connect(UUID clientId) throws RemoteException;

    CartSnapshot getCart(UUID clientId) throws RemoteException;

    String addToCart(UUID clientId, String productId) throws RemoteException;

    String removeFromCart(UUID clientId, String productId) throws RemoteException;

    Order buy(UUID clientId, UUID orderId) throws RemoteException, PurchaseException;

    Order getOrderStatus(UUID clientId, UUID orderId) throws RemoteException, PurchaseException;
}
