package server;

import java.util.List;
import java.util.Collections;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;
import org.apache.zookeeper.data.Stat;

public final class Lock implements AutoCloseable {
    private final ZooKeeper zk;
    private final String path;

    private Lock(ZooKeeper zk, String path) {
        this.zk = zk;
        this.path = path;
    }

    public String path() {
        return path;
    }

    private static void invalidateSession(ZooKeeper zk, Exception original) {
        boolean interrupted = Thread.interrupted() || original instanceof InterruptedException;

        try {
            zk.close();

        } catch (InterruptedException e) {
            original.addSuppressed(e);
            interrupted = true;

        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static Lock acquire(ZooKeeper zk, String root) throws KeeperException, InterruptedException {
        ZkUtils.createIfAbsent(zk, root, new byte[0]);
        String path;

        try {
            path = zk.create(root + "/lock-", new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);
        } catch (KeeperException.ConnectionLossException | KeeperException.OperationTimeoutException | InterruptedException e) {
            invalidateSession(zk, e);
            throw e;
        }

        Lock lock = new Lock(zk, path);

        try {
            lock.awaitOwnership(root);
            return lock;

        } catch (KeeperException | InterruptedException | RuntimeException e) {
            try {
                lock.close();
            } catch (Exception cleanupError) {
                e.addSuppressed(cleanupError);
            }

            throw e;
        }
    }

    private void awaitOwnership(String root) throws KeeperException, InterruptedException {
        String name = path.substring(path.lastIndexOf('/') + 1);

        while (true) {

            ensureConnected();

            List<String> contenders = zk.getChildren(root, false);

            contenders.removeIf(node -> !node.startsWith("lock-"));

            Collections.sort(contenders);

            int index = contenders.indexOf(name);

            if (index == -1) {
                throw new IllegalStateException("Competidor a trava nao existe mais");
            }

            if (index == 0) {
                ensureConnected();

                System.out.println("[LOCK] Adquirido: " + path);

                return;
            }

            String predecessor = root + "/" + contenders.get(index - 1);

            CountDownLatch changed = new CountDownLatch(1);

            Stat stat = zk.exists(predecessor, event -> changed.countDown());

            if (stat == null) {
                continue;
            }

            System.out.println("[LOCK] Esperando: " + path + " por " + predecessor);

            while (!changed.await(1, TimeUnit.SECONDS)) {
                ensureConnected();
            }
        }
    }

    private void ensureConnected() {
        if (zk.getState() != ZooKeeper.States.CONNECTED) {
            throw new IllegalStateException("Nao conectado a uma sessao do ZooKeeper");
        }
    }

    @Override
    public void close() throws KeeperException, InterruptedException {
        try {
            zk.delete(path, -1);

            System.out.println("[LOCK] Liberado: " + path);

        } catch (KeeperException.NoNodeException | KeeperException.SessionExpiredException e) {
            System.out.println("[LOCK] Nao mais pertencido: " + path);
        } catch (KeeperException | InterruptedException e) {
            invalidateSession(zk, e);
            throw e;
        }
    }
}
