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
            throw new IllegalArgumentException("Tamanho da barreira deve ser positivo.");
        }

        this.zk = zk;
        this.size = size;
    }

     private void ensureConnected() {
        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("Nao conectado a uma sessao do ZooKeeper");
        }
    }   

    public void initialize() throws KeeperException, InterruptedException {
        byte[] expected = Integer.toString(size).getBytes(StandardCharsets.UTF_8);

        ZkUtils.createIfAbsent(zk, "/ce_shop", new byte[0]);
        ZkUtils.createIfAbsent(zk, ROOT, expected);

        byte[] configured = zk.getData(ROOT, false, null);

        if (!Arrays.equals(expected, configured)) {
            throw new IllegalStateException("Servidores tem tamanhos diferentes de barreira");
        }
    }

    public void enter() throws KeeperException, InterruptedException {
        if (zk.exists(READY, false) != null) {
            System.out.println("[BARRIER] Ja liberada.");

            return;
        }

        String participant = zk.create(ROOT + "/participant-", new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);
        System.out.println("[BARRIER] Se juntou: " + participant);

        while (true) {
            ensureConnected();

            CountDownLatch changed = new CountDownLatch(1);

            List<String> children = zk.getChildren(ROOT, event -> changed.countDown());

            if (children.contains("ready")) {
                System.out.println("[BARRIER] Liberada.");

                return;
            }

            List<String> participants = children.stream().filter(name -> name.startsWith("participant-")).toList();

            if (participants.size() >= size) {
                tryRelease(participants);
                continue;
            }

            System.out.printf("[BARRIER] Esperando: %d/%d servidores.%n", participants.size(), size);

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

            System.out.println("[BARRIER] Limite de inicializacao alcancado.");
        } catch (KeeperException.NodeExistsException | KeeperException.NoNodeException e) {
            // A barreira ja abriu ou um participante saiu.
        }
    }

}
