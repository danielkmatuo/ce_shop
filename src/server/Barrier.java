package server;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.Op;
import org.apache.zookeeper.ZooDefs.Ids;

public final class Barrier {

    private final ZooKeeper zk;
    private final int size;

    private static final String ROOT = "/ce_shop/barrier";

    private static final String READY = ROOT + "/ready";

    public Barrier(ZooKeeper zk, int size) {
        if (size <= 0) {
            throw new IllegalArgumentException("Barrier size must be positive.");
        }

        this.zk = zk;
        this.size = size;
    }

     private void ensureConnected() {
        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("ZooKeeper session is not connected.");
        }
    }   

    public void initialize() throws KeeperException, InterruptedException {
        byte[] expected = Integer.toString(size).getBytes(StandardCharsets.UTF_8);

        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);
        ZkUtils.createIfAbsent(zk, ROOT, expected);

        byte[] configured = zk.getData(ROOT, false, null);

        if (!Arrays.equals(expected, configured)) {
            throw new IllegalStateException("Servers have different barrier sizes.");
        }
    }

    public void enter() throws KeeperException, InterruptedException {
        if (zk.exists(READY, false) != null) {
            System.out.println("[BARRIER] Already released.");

            return;
        }

        String participant = zk.create(ROOT + "/participant-", new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);
        System.out.println("[BARRIER] Joined: " + participant);

        while (true) {
            ensureConnected();

            CountDownLatch changed = new CountDownLatch(1);

            List<String> children = zk.getChildren(ROOT, event -> changed.countDown());

            if (children.contains("ready")) {
                System.out.println("[BARRIER] Released.");

                return;
            }

            List<String> participants = children.stream().filter(name -> name.startsWith("participant-")).toList();

            if (participants.size() >= size) {
                tryRelease(participants);
                continue;
            }

            System.out.printf("[BARRIER] Waiting: %d/%d servers.%n", participants.size(), size);

            while (!changed.await(1, TimeUnit.SECONDS)) {
                ensureConnected();
            }
        }
    }

    private void tryRelease(List<String> participants) throws KeeperException, InterruptedException {
        List<Op> operations = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            operations.add(Op.check(ROOT + "/" + participants.get(i), 0));
        }

        operations.add(Op.create(READY, new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT));

        try {
            zk.multi(operations);

            System.out.println("[BARRIER] Startup threshold reached.");

        } catch (KeeperException.NodeExistsException e) {

            // Another server released the barrier.

        } catch (KeeperException.NoNodeException e) {

            // A participant disappeared.
            // Recheck the barrier condition.
        }
    }

}
