package shared;

import java.io.Serializable;

public record Product(String id, String name, int priceCents, int stock) implements Serializable {
    public Product {
        if (stock < 0 || priceCents < 0) {
            throw new IllegalArgumentException("Dados invalidos para produto");
        } 
    }
}
