package shared;

import java.io.Serializable;
import java.util.Map;

public record Cart(Map<String, Integer> items, String pendingOrderId) implements Serializable {
    public Cart {
        items = Map.copyOf(items);

        for (var item : items.entrySet()) {
            String productId = item.getKey();
            int quantity = item.getValue();

            if (!productId.matches("[0-9]+")) {
                throw new IllegalArgumentException("Invalid product ID: " + productId);
            }

            if (quantity <= 0) {
                throw new IllegalArgumentException("Invalid quantity for product: " + productId);
            }
        }
    }

    public Cart() {
        this(Map.of(), null);
    }
}
