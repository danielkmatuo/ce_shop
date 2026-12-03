package server;

import java.util.List;
import java.nio.charset.StandardCharsets;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

public final class LeaderElection {
    private final ZooKeeper zk;
    private final int serverPort;

    private static final String ROOT = "/ce_shop/election";

    public LeaderElection(ZooKeeper zk, int serverPort) {
        this.zk = zk;
        this.serverPort = serverPort;
    }

    public void initialize() throws KeeperException, InterruptedException {
        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);
        ZkUtils.createIfAbsent(zk, ROOT, new byte[0]);
    }

    private void ensureConnected() {
        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("ZooKeeper session is not connected.");
        }
    }

    private void awaitLeadership(String path) throws KeeperException, InterruptedException {
        String name = path.substring(path.lastIndexOf('/') + 1);

        while (true) {
            ensureConnected();

            List<String> candidates = zk.getChildren(ROOT, false).stream().filter(node -> node.startsWith("n-")).sorted().toList();

            int index = candidates.indexOf(name);

            if (index == -1) {
                throw new IllegalStateException("Election candidate no longer exists.");
            }

            if (index == 0) {
                ensureConnected();
                return;
            }

            String predecessor = ROOT + "/" + candidates.get(index - 1);

            CountDownLatch changed = new CountDownLatch(1);

            Stat stat = zk.exists(predecessor, event -> changed.countDown());

            if (stat == null) {
                continue;
            }

            System.out.println("[ELECTION] Role: FOLLOWER" + " (server " + serverPort + ")");

            System.out.println("[ELECTION] Watching: " + predecessor);

            while (!changed.await(1, TimeUnit.SECONDS)) {
                ensureConnected();
            }
        }
    }

    public String elect() throws KeeperException, InterruptedException {
        ensureConnected();

        byte[] data = Integer.toString(serverPort).getBytes(StandardCharsets.UTF_8);

        String path = zk.create(ROOT + "/n-", data, Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);

        System.out.println("[ELECTION] Joined: " + path + " (server " + serverPort + ")");

        awaitLeadership(path);

        return path;
    }

    private void holdLeadership(String path) throws KeeperException, InterruptedException {
        CountDownLatch changed = new CountDownLatch(1);

        Stat stat = zk.exists(path, event -> changed.countDown());

        if (stat == null) {
            throw new IllegalStateException("Leadership candidate disappeared.");
        }

        ensureConnected();

        System.out.println("[ELECTION] Role: LEADER" + " (server " + serverPort + ")");

        System.out.println("[ELECTION] Leader candidate: " + path);

        // The purchase consumer will be integrated here
        // during the next implementation stage.

        while (!changed.await(1, TimeUnit.SECONDS)) {
            ensureConnected();
        }

        throw new IllegalStateException("Leadership changed or became uncertain.");
    }

    public void run() throws KeeperException, InterruptedException {
        String leaderPath = elect();

        holdLeadership(leaderPath);
    }
}
