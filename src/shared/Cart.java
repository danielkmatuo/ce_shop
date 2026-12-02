package shared;

import java.io.Serializable;
import java.util.Map;

public record Cart(Map<String, Integer> items, String pendingOrderId) implements Serializable {
    public Cart {
        items = Map.copyOf(items);
    }

    public Cart() {
        this(Map.of(), null);
    }
}
