package server;

import shared.Product;
import shared.ShopAdmin;

import java.rmi.RemoteException;
import java.util.List;

/**
 * Objeto RMI de ADMINISTRACAO, exportado separado do ShopServer.
 * Assim o stub do comprador implementa apenas Shop e o do administrador apenas
 * ShopAdmin: cada programa so precisa conhecer a sua propria interface.
 */
public class AdminService implements ShopAdmin {
    private final Catalog catalog;

    public AdminService(Catalog catalog) {
        this.catalog = catalog;
    }

    @Override
    public List<Product> listProducts() throws RemoteException {
        try {
            return catalog.listProducts();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel recuperar produtos", e);
        }
    }

    @Override
    public String restock(String productId, int quantity) throws RemoteException {
        if (productId == null || !productId.matches("[0-9]+")) {
            return "Produto nao encontrado.";
        }

        try {
            return catalog.restock(productId, quantity);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RemoteException("Interrompido", e);
        } catch (Exception e) {
            throw new RemoteException("Nao foi possivel repor o estoque", e);
        }
    }
}
