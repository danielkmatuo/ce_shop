package server;

import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.Op;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

public final class Queue {
    private final ZooKeeper zk;
    private final String root;

    private static final String ROOT = "/ce_shop/queue";

    public record Entry(String path, UUID orderId, int version) {}

    public Queue(ZooKeeper zk) {
        this(zk, ROOT);
    }

    public Queue(ZooKeeper zk, String root) {
        this.zk = zk;
        this.root = root;
    }

    private void ensureConnected() {
        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("ZooKeeper session is not connected.");
        }
    }

    public void initialize() throws KeeperException, InterruptedException {
        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);
        ZkUtils.createIfAbsent(zk, root, new byte[0]);
    }

    public Op enqueueOp(UUID orderId) {
        byte[] data = orderId.toString().getBytes(StandardCharsets.UTF_8);

        return Op.create(root + "/order-", data, Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT_SEQUENTIAL);
    }

    private Entry readFirst(List<String> children) throws KeeperException, InterruptedException {
        String first = children.stream().filter(name -> name.startsWith("order-")).min(String::compareTo).orElse(null);

        if (first == null) {
            return null;
        }

        String path = root + "/" + first;
        Stat stat = new Stat();

        byte[] data = zk.getData(path, false, stat);

        UUID orderId = UUID.fromString(new String(data, StandardCharsets.UTF_8));

        return new Entry(path, orderId, stat.getVersion());
    }

    public Entry peek() throws KeeperException, InterruptedException {
        while (true) {
            ensureConnected();

            List<String> children = zk.getChildren(root, false);

            try {
                return readFirst(children);
            } catch (KeeperException.NoNodeException e) {
                // The first entry disappeared.
                // Re-evaluate the queue.
            }
        }
    }

    public Entry awaitHead() throws KeeperException, InterruptedException {
        while (true) {
            ensureConnected();

            CountDownLatch changed = new CountDownLatch(1);

            List<String> children = zk.getChildren(root, event -> changed.countDown());

            try {
                Entry entry = readFirst(children);

                if (entry != null) {
                    return entry;
                }

            } catch (KeeperException.NoNodeException e) {
                continue;
            }

            System.out.println("[QUEUE] Waiting for orders.");

            while (!changed.await(1, TimeUnit.SECONDS)) {
                ensureConnected();
            }
        }
    }

    public Op removeOp(Entry entry) {
        return Op.delete(entry.path(), entry.version());
    }
}
