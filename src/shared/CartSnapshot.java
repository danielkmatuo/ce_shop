package shared;

import java.io.Serializable;

public record CartSnapshot(Cart cart, long totalCents) implements Serializable {}
