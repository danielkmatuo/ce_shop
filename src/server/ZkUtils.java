package server;

import java.io.*;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;

public final class ZkUtils {
    private ZkUtils() {}

    public static byte[] serialize(Serializable object) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(object);
        }

        return bytes.toByteArray();
    }

    public static <T> T deserialize(byte[] data, Class<T> type) throws IOException, ClassNotFoundException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data))) {
            return type.cast(in.readObject());
        }
    }

    /**
     * Atraso opcional para DEMONSTRACAO: mantem o lock por alguns ms para que a
     * disputa pelo lock fique visivel ("[LOCK] Esperando").
     * Ative com: set CE_SHOP_DEMO_DELAY_MS=5000 (ou -Dce_shop.demoDelayMs=5000).
     */
    public static long demoDelayMs() {
        Long property = Long.getLong("ce_shop.demoDelayMs");
        if (property != null) {
            return Math.max(0, property);
        }
        String env = System.getenv("CE_SHOP_DEMO_DELAY_MS");
        try {
            return env == null ? 0 : Math.max(0, Long.parseLong(env.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static void demoPause(String what) throws InterruptedException {
        long ms = demoDelayMs();
        if (ms > 0) {
            System.out.printf("[DEMO] %s: segurando o lock por %d ms%n", what, ms);
            Thread.sleep(ms);
        }
    }

    public static void createIfAbsent(ZooKeeper zk, String path, byte[] data) throws KeeperException, InterruptedException {
        try {
            zk.create(path, data, Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT);
        } catch (KeeperException.NodeExistsException e) {}
    }
}
