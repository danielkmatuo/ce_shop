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
import org.apache.zookeeper.Watcher;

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
            throw new IllegalStateException("Nao conectado a uma sessao ZooKeeper");
        }
    }

    private void awaitLeadership(String path) throws KeeperException, InterruptedException {
        String name = path.substring(path.lastIndexOf('/') + 1);

        while (true) {
            ensureConnected();

            List<String> candidates = zk.getChildren(ROOT, false).stream().filter(node -> node.startsWith("n-")).sorted().toList();

            int index = candidates.indexOf(name);

            if (index == -1) {
                throw new IllegalStateException("Candidato para eleicao nao existe mais.");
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

            System.out.println("[ELECTION] Funcao: SEGUIDOR" + " (servidor " + serverPort + ")");

            System.out.println("[ELECTION] Assistindo: " + predecessor);

            while (!changed.await(1, TimeUnit.SECONDS)) {
                ensureConnected();
            }
        }
    }

    public String elect() throws KeeperException, InterruptedException {
        ensureConnected();

        byte[] data = Integer.toString(serverPort).getBytes(StandardCharsets.UTF_8);

        String path = zk.create(ROOT + "/n-", data, Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);

        System.out.println("[ELECTION] Se juntou: " + path + " (servidor " + serverPort + ")");

        awaitLeadership(path);

        return path;
    }

    private void holdLeadership(String path, OrderProcessor processor) throws Exception {
        Thread worker = Thread.currentThread();

        Stat stat = zk.exists(path, event -> {
            if (event.getType() != Watcher.Event.EventType.None || event.getState() != Watcher.Event.KeeperState.SyncConnected) {
                worker.interrupt();
            }
        });

        if (stat == null) {
            throw new IllegalStateException("Candidato a lideranca sumiu.");
        }

        ensureConnected();

        System.out.println("[ELECTION] Funcao: LIDER" + " (servidor " + serverPort + ")");

        System.out.println("[ELECTION] Candidato a lider: " + path);

        processor.run(path);
    }

    public void run(OrderProcessor processor) throws Exception {
        String leaderPath = elect();

        holdLeadership(leaderPath, processor);
    }
}
