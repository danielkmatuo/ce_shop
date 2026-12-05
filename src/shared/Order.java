package shared;

import java.io.Serializable;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;

public record Order(UUID id, UUID clientId, Map<String, Integer> items, Status status, String message) implements Serializable {
    public enum Status {
        PENDING,
        COMPLETED,
        REJECTED
    }

    public Order {
        Objects.requireNonNull(id);
        Objects.requireNonNull(clientId);
        Objects.requireNonNull(status);

        items = new Cart(items, null).items();

        if (items.isEmpty()) {
            throw new IllegalArgumentException("Pedido nao pode estar em branco.");
        }
    }

    public Order(UUID id, UUID clientId, Map<String, Integer> items) {
        this(
            id,
            clientId,
            items,
            Status.PENDING,
            "Pedido enviado."
        );
    }
}
