package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;
import java.util.List;

/**
 * Interface RMI de ADMINISTRACAO, separada da interface do comprador (Shop).
 * Cada servidor publica as duas no RMI Registry: "Shop" e "ShopAdmin".
 */
public interface ShopAdmin extends Remote {
    List<Product> listProducts() throws RemoteException;

    /** Repoe estoque usando o lock distribuido do produto. */
    String restock(String productId, int quantity) throws RemoteException;
}
