package shared;

import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;

import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.apache.zookeeper.ZooDefs.Ids;

public final class ServerDirectory {
    private static final String ROOT = "/ce_shop/servers";

    public record Endpoint(String host, int port, String service) {}

    public static void register(ZooKeeper zk, String host, int port) throws KeeperException, InterruptedException {
        try {
            zk.create(ROOT, new byte[0], Ids.OPEN_ACL_UNSAFE, CreateMode.PERSISTENT);
        } catch (KeeperException.NodeExistsException e) {
            // Outro servidor ja criou o registro.
        }

        String endpoint = host + "\n" + port + "\nShop";

        String path = zk.create(ROOT + "/server-", endpoint.getBytes(StandardCharsets.UTF_8), Ids.OPEN_ACL_UNSAFE, CreateMode.EPHEMERAL_SEQUENTIAL);

        System.out.println("[DISCOVERY] Registered: " + path + " (" + host + ":" + port + ")");
    }

    public static List<Endpoint> discover(ZooKeeper zk) throws KeeperException, InterruptedException {
        List<Endpoint> endpoints = new ArrayList<>();

        List<String> children;

        try {
            children = zk.getChildren(ROOT, false);
        } catch (KeeperException.NoNodeException e) {
            return endpoints;
        }

        for (String child : children) {
            if (!child.startsWith("server-")) {
                continue;
            }

            try {
                byte[] data = zk.getData(ROOT + "/" + child, false, null);

                String[] fields = new String(data, StandardCharsets.UTF_8).split("\n");

                endpoints.add(new Endpoint(fields[0], Integer.parseInt(fields[1]), fields[2]));

            } catch (KeeperException.NoNodeException e) {
                // O servidor saiu durante a consulta.
            }
        }

        return endpoints;
    }
}
