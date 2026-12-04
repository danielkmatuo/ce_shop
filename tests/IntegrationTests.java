import java.rmi.registry.LocateRegistry;
import java.util.*;
import java.util.concurrent.*;
import org.apache.zookeeper.ZooKeeper;
import org.apache.zookeeper.Watcher;
import org.apache.zookeeper.Op;
import server.Lock;
import server.Queue;
import shared.*;

/** Test-only client; uses the real RMI interface and ZooKeeper API. */
public final class IntegrationTests {
    private static final UUID PERSISTENT_CART = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String BARRIER = "/ce_shop/barrier";
    private static final String CART_LOCKS = "/ce_shop/locks/carts/";

    interface Checked { boolean run() throws Exception; }
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
    static void equal(Object actual, Object expected, String message) {
        check(Objects.equals(actual, expected), message + ": expected " + expected + ", got " + actual);
    }
    static void pass(String message) { System.out.println("PASS: " + message); }
    static void until(Checked condition, String message) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < end) {
            if (condition.run()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("Timed out: " + message);
    }
    static Shop shop(int port) throws Exception {
        return (Shop) LocateRegistry.getRegistry("127.0.0.1", port).lookup("Shop");
    }
    static ZooKeeper connect(String address) throws Exception {
        CountDownLatch connected = new CountDownLatch(1);
        ZooKeeper zk = new ZooKeeper(address, 3000, e -> {
            if (e.getState() == Watcher.Event.KeeperState.SyncConnected) connected.countDown();
        });
        if (!connected.await(10, TimeUnit.SECONDS)) {
            zk.close();
            throw new AssertionError("ZooKeeper connection timed out");
        }
        return zk;
    }
    static void cart(Shop shop, UUID id, Map<String,Integer> expected, long cents) throws Exception {
        CartSnapshot s = shop.getCart(id);
        equal(s.cart().items(), expected, "cart contents");
        equal(s.totalCents(), cents, "cart total");
    }
    static boolean matches(Shop shop, UUID id, Map<String,Integer> expected, long cents) throws Exception {
        CartSnapshot s = shop.getCart(id);
        return s.cart().items().equals(expected) && s.totalCents() == cents;
    }
    static void rmi(int first, int second, String address) throws Exception {
        Shop a = shop(first), b = shop(second);
        List<Product> products = a.listProducts();
        equal(products.size(), 3, "catalog size");
        equal(a.getProduct("001"), new Product("001", "Keyboard", 15000, 10), "keyboard");
        equal(a.getProduct("002"), new Product("002", "Mouse", 8000, 20), "mouse");
        equal(a.getProduct("003"), new Product("003", "Monitor", 90000, 5), "monitor");
        equal(a.getProduct("999"), null, "unknown id");
        equal(a.getProduct("abc"), null, "malformed id");
        equal(a.getProduct("../001"), null, "invalid path id");
        equal(a.getProduct(null), null, "null product id");
        int number = a.registerClient();
        equal(a.registerClient(), number + 1, "local client numbers");
        pass("catalog, invalid IDs, per-server client numbering");

        UUID id = UUID.randomUUID(), other = UUID.randomUUID();
        a.connect(id); a.connect(other);
        cart(a, id, Map.of(), 0);
        equal(a.addToCart(id,"001"), "Product added.", "ADD");
        cart(a,id,Map.of("001",1),15000);
        equal(a.addToCart(id,"001"), "Product added.", "repeated ADD");
        equal(a.addToCart(id,"002"), "Product added.", "second product");
        cart(a,id,Map.of("001",2,"002",1),38000);
        equal(a.removeFromCart(id,"001"), "Product removed.", "REMOVE");
        cart(a,id,Map.of("001",1,"002",1),23000);
        equal(a.removeFromCart(id,"001"), "Product removed.", "remove last unit");
        cart(a,id,Map.of("002",1),8000);
        equal(a.removeFromCart(id,"001"), "Product is not in your cart.", "missing item");
        equal(a.addToCart(id,"999"), "Product not found.", "nonexistent product");
        equal(a.addToCart(id,"abc"), "Product not found.", "invalid product");
        equal(a.addToCart(null,"001"), "Invalid client ID.", "null client");
        cart(a,other,Map.of(),0);
        b.connect(id);
        until(() -> matches(b,id,Map.of("002",1),8000), "shared cart after reconnect");
        equal(b.removeFromCart(id,"002"), "Product removed.", "remove via second server");
        until(() -> matches(a,id,Map.of(),0), "cross-server removal");
        equal(a.listProducts(), products, "stock unchanged by carts");
        try (ZooKeeper zk = connect(address)) {
            until(() -> zk.getChildren(CART_LOCKS + id,false).isEmpty(), "lock cleanup after return");
        }
        pass("cart totals, validation, isolation, shared state, idempotent connect, lock cleanup and unchanged stock");

        UUID concurrent = UUID.randomUUID();
        a.connect(concurrent); b.connect(concurrent);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (boolean add : new boolean[]{true,false}) {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> jobs = new ArrayList<>();
                for (Shop server : List.of(a,b)) {
                    jobs.add(pool.submit(() -> {
                        start.await();
                        for (int i=0;i<10;i++) {
                            String result = add ? server.addToCart(concurrent,"001") : server.removeFromCart(concurrent,"001");
                            equal(result, add ? "Product added." : "Product removed.", "concurrent mutation");
                        }
                        return null;
                    }));
                }
                start.countDown();
                for (Future<?> job : jobs) job.get(30,TimeUnit.SECONDS);
                Map<String,Integer> expected = add ? Map.of("001",20) : Map.of();
                long total = add ? 300000L : 0L;
                until(() -> matches(a,concurrent,expected,total) && matches(b,concurrent,expected,total), "concurrent cart final state");
            }
        } finally { pool.shutdownNow(); }
        equal(a.listProducts(), products, "concurrent cart mutations do not reserve stock");
        pass("20 concurrent additions and 20 concurrent removals across two RMI servers");
        a.connect(PERSISTENT_CART);
        equal(a.addToCart(PERSISTENT_CART,"003"), "Product added.", "seed persistence test");
        pass("seed cart for server restart test");
    }
    static void locks(String address) throws Exception {
        String root = "/ce_shop/locks/test-" + UUID.randomUUID();
        String independent = root + "-independent";
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (ZooKeeper a=connect(address); ZooKeeper b=connect(address); ZooKeeper c=connect(address)) {
            try (Lock first = Lock.acquire(a, root)) {
                Future<Lock> second = pool.submit(() -> Lock.acquire(b,root));
                until(() -> a.getChildren(root,false).size()==2,"second contender queued");
                Future<Lock> third = pool.submit(() -> Lock.acquire(c,root));
                until(() -> a.getChildren(root,false).size()==3,"third contender queued");
                check(!second.isDone() && !third.isDone(),"waiters must not acquire while first holds lock");
                try (Lock unrelated = Lock.acquire(c,independent)) {
                    check(!second.isDone() && !third.isDone(),"independent lock does not release original lock");
                }
                // Explicit release to advance the queue. close() tolerates a second call at block exit.
                first.close();
                try (Lock next = second.get(20,TimeUnit.SECONDS)) {
                    check(!third.isDone(),"third must wait for second");
                }
                try (Lock last = third.get(20,TimeUnit.SECONDS)) {
                    check(last.path().startsWith(root+"/"),"third contender path");
                }
            }
            until(() -> a.getChildren(root,false).isEmpty(),"all lock contenders removed");
            pass("mutual exclusion, FIFO predecessor order, independent lock namespaces, cleanup");
            try {
                try (Lock ignored=Lock.acquire(a,root)) { throw new IllegalArgumentException("test exception"); }
            } catch (IllegalArgumentException expected) { /* try-with-resources should release */ }
            until(() -> a.getChildren(root,false).isEmpty(),"exception releases lock");
            pass("lock cleanup after critical-section exception");
        } finally { pool.shutdownNow(); }

        String sessionRoot = root + "-session";
        ExecutorService waiter = Executors.newSingleThreadExecutor();
        ZooKeeper owner = connect(address);
        try (ZooKeeper successor = connect(address)) {
            Lock ignored = Lock.acquire(owner,sessionRoot);
            Future<Lock> next = waiter.submit(() -> Lock.acquire(successor,sessionRoot));
            until(() -> owner.getChildren(sessionRoot,false).size()==2,"session-close test contender queued");
            check(!next.isDone(),"successor blocked before owner session closes");
            owner.close();
            try (Lock acquired = next.get(20,TimeUnit.SECONDS)) {
                check(acquired.path().startsWith(sessionRoot+"/"),"successor acquired after session close");
            }
            until(() -> successor.getChildren(sessionRoot,false).isEmpty(),"session close test cleanup");
            pass("ephemeral lock removal and successor progress after owner session closes");
        } finally { try { owner.close(); } finally { waiter.shutdownNow(); } }
    }

    static void queue(String address) throws Exception {

        String root = "/ce_shop/test-queue-" + UUID.randomUUID();

        ExecutorService pool =
            Executors.newSingleThreadExecutor();

        try (
            ZooKeeper a = connect(address);
            ZooKeeper b = connect(address)
        ) {

            Queue producerA =
                new Queue(a, root);

            Queue producerB =
                new Queue(b, root);

            Queue consumer =
                new Queue(b, root);

            producerA.initialize();
            producerB.initialize();

            equal(
                consumer.peek(),
                null,
                "initial queue must be empty"
            );

            UUID first = UUID.randomUUID();
            UUID second = UUID.randomUUID();
            UUID third = UUID.randomUUID();

            Future<Queue.Entry> waiting =
                pool.submit(consumer::awaitHead);

            Thread.sleep(500);

            check(
                !waiting.isDone(),
                "consumer must wait on empty queue"
            );

            a.multi(List.of(
                producerA.enqueueOp(first)
            ));

            Queue.Entry head =
                waiting.get(20, TimeUnit.SECONDS);

            equal(
                head.orderId(),
                first,
                "consumer awakened by producer"
            );

            b.multi(List.of(
                producerB.enqueueOp(second)
            ));

            a.multi(List.of(
                producerA.enqueueOp(third)
            ));

            until(
                () -> b.getChildren(root, false).size() == 3,
                "all entries available"
            );

            equal(
                consumer.peek().orderId(),
                first,
                "FIFO ordering"
            );

            equal(
                consumer.peek().orderId(),
                first,
                "peek must not delete the order"
            );

            // Test-only removal of entries.
            for (UUID expected : List.of(first, second, third)) {

                Queue.Entry entry = consumer.peek();

                equal(
                    entry.orderId(),
                    expected,
                    "queue insertion order"
                );

                b.multi(List.of(
                    consumer.removeOp(entry)
                ));
            }

            equal(
                consumer.peek(),
                null,
                "queue empty after removals"
            );

            // Verify persistence after producer disconnects.
            UUID persistent = UUID.randomUUID();

            a.multi(List.of(
                producerA.enqueueOp(persistent)
            ));

            a.close();

            until(
                () -> consumer.peek() != null,
                "persistent entry remains available"
            );

            equal(
                consumer.peek().orderId(),
                persistent,
                "entry survives producer session closure"
            );

            b.multi(List.of(
                consumer.removeOp(consumer.peek())
            ));

            pass(
                "queue FIFO, watch notifications, " +
                "multiple producers, non-destructive " +
                "reads and persistence"
            );

        } finally {
            pool.shutdownNow();
        }
    }

    static void orders(
        int first,
        int second,
        String address
    ) throws Exception {

        Shop a = shop(first);
        Shop b = shop(second);

        UUID client = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        a.connect(client);

        int keyboardStock = a.getProduct("001").stock();
        int mouseStock = a.getProduct("002").stock();

        // Empty cart validation.
        try {
            a.buy(client, orderId);
            throw new AssertionError(
                "Empty purchase must fail"
            );
        } catch (PurchaseException expected) {
            // Expected.
        }

        equal(
            a.getOrderStatus(client, orderId),
            null,
            "invalid submission creates no order"
        );

        // Successful multi-product purchase.
        a.addToCart(client, "001");
        a.addToCart(client, "001");
        b.addToCart(client, "002");

        // Concurrent duplicate submission.
        ExecutorService pool =
            Executors.newFixedThreadPool(2);

        try {
            CountDownLatch start = new CountDownLatch(1);

            Future<Order> requestA = pool.submit(() -> {
                start.await();
                return a.buy(client, orderId);
            });

            Future<Order> requestB = pool.submit(() -> {
                start.await();
                return b.buy(client, orderId);
            });

            start.countDown();

            for (Future<Order> request :
                    List.of(requestA, requestB)) {

                Order submitted = request.get(
                    30, TimeUnit.SECONDS
                );

                equal(
                    submitted.id(),
                    orderId,
                    "duplicate order identifier"
                );

                equal(
                    submitted.items(),
                    Map.of("001", 2, "002", 1),
                    "immutable order snapshot"
                );
            }
        } finally {
            pool.shutdownNow();
        }

        Order result = awaitFinalOrder(b, client, orderId);

        equal(
            result.status(),
            Order.Status.COMPLETED,
            "successful purchase"
        );

        until(() ->
            a.getProduct("001").stock() == keyboardStock - 2 &&
            a.getProduct("002").stock() == mouseStock - 1,
            "inventory updated"
        );

        until(() ->
            b.getCart(client).cart().items().isEmpty() &&
            b.getCart(client).cart().pendingOrderId() == null,
            "completed purchase clears cart"
        );

        // Retrying a completed purchase.
        equal(
            b.buy(client, orderId),
            result,
            "completed order retry"
        );

        equal(
            a.getProduct("001").stock(),
            keyboardStock - 2,
            "duplicate does not decrement stock"
        );

        // Another client cannot reuse the order ID.
        UUID other = UUID.randomUUID();
        b.connect(other);
        b.addToCart(other, "003");

        try {
            b.buy(other, orderId);
            throw new AssertionError(
                "Another client cannot reuse order ID"
            );
        } catch (PurchaseException expected) {
            // Expected.
        }

        equal(
            b.getOrderStatus(other, orderId),
            null,
            "another client's order is unavailable"
        );

        pass(
            "successful atomic checkout and duplicate detection"
        );

        // Purchase rejection and atomic rollback.
        UUID rejectedId = UUID.randomUUID();

        a.addToCart(client, "001");

        for (int i = 0; i < mouseStock; i++) {
            a.addToCart(client, "002");
        }

        Map<String, Integer> expectedCart =
            Map.of("001", 1, "002", mouseStock);

        a.buy(client, rejectedId);

        Order rejected = awaitFinalOrder(
            b, client, rejectedId
        );

        equal(
            rejected.status(),
            Order.Status.REJECTED,
            "insufficient stock"
        );

        equal(
            b.getProduct("001").stock(),
            keyboardStock - 2,
            "rejection preserves keyboard stock"
        );

        equal(
            b.getProduct("002").stock(),
            mouseStock - 1,
            "rejection preserves mouse stock"
        );

        until(() ->
            a.getCart(client).cart().items().equals(expectedCart) &&
            a.getCart(client).cart().pendingOrderId() == null,
            "rejected cart preserved and unfrozen"
        );

        equal(
            a.buy(client, rejectedId),
            rejected,
            "rejected order retry"
        );

        try (ZooKeeper zk = connect(address)) {
            Queue queue = new Queue(zk);

            until(
                () -> queue.peek() == null,
                "queue empty after finalization"
            );
        }

        pass(
            "atomic rejection, cart recovery "
            + "and queue cleanup"
        );
    }

    static void election(
        String address,
        int expectedCount,
        int expectedLeaderPort
    ) throws Exception {

        String root = "/ce_shop/election";

        try (ZooKeeper zk = connect(address)) {

            until(() -> {

                List<String> candidates =
                    zk.getChildren(root, false)
                        .stream()
                        .filter(n -> n.startsWith("n-"))
                        .sorted()
                        .toList();

                if (candidates.size() != expectedCount) {
                    return false;
                }

                if (candidates.isEmpty()) {
                    return false;
                }

                try {

                    byte[] data = zk.getData(
                        root + "/" + candidates.get(0),
                        false,
                        null
                    );

                    String port = new String(
                        data,
                        java.nio.charset.StandardCharsets.UTF_8
                    );

                    return port.equals(
                        Integer.toString(expectedLeaderPort)
                    );

                } catch (
                    org.apache.zookeeper.KeeperException
                        .NoNodeException e
                ) {
                    return false;
                }

            }, "expected election candidates and leader");

            pass(
                "Election has " + expectedCount
                + " candidates; leader is server "
                + expectedLeaderPort
            );
        }
    }

    static void pendingOrder(
        String address,
        int port
    ) throws Exception {

        Shop survivor = shop(port);

        UUID client = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        survivor.connect(client);

        int originalStock =
            survivor.getProduct("001").stock();

        survivor.addToCart(client, "001");

        survivor.buy(client, orderId);

        Order result = awaitFinalOrder(
            survivor, client, orderId
        );

        equal(
            result.status(),
            Order.Status.COMPLETED,
            "new leader processes orders"
        );

        until(() ->
            survivor.getProduct("001").stock()
                == originalStock - 1,
            "stock updated by successor"
        );

        until(() ->
            survivor.getCart(client).cart().items().isEmpty() &&
            survivor.getCart(client).cart().pendingOrderId() == null,
            "successor clears cart"
        );

        try (ZooKeeper zk = connect(address)) {
            Queue queue = new Queue(zk);

            until(
                () -> queue.peek() == null,
                "successor consumes queue"
            );
        }

        pass("new leader successfully processes purchases");
    }

    static Order awaitFinalOrder(
        Shop shop,
        UUID clientId,
        UUID orderId
    ) throws Exception {

        until(() -> {
            Order order = shop.getOrderStatus(
                clientId, orderId
            );

            return order != null &&
                order.status() != Order.Status.PENDING;

        }, "order finalization");

        return shop.getOrderStatus(clientId, orderId);
    }

    static void competingOrders(
        int first,
        int second
    ) throws Exception {

        Shop a = shop(first);
        Shop b = shop(second);

        String productId = "003";

        // Leave exactly one monitor in stock.
        UUID setupClient = UUID.randomUUID();
        UUID setupOrder = UUID.randomUUID();

        a.connect(setupClient);

        int stock = a.getProduct(productId).stock();

        check(stock > 0, "test requires available stock");

        if (stock > 1) {
            for (int i = 0; i < stock - 1; i++) {
                a.addToCart(setupClient, productId);
            }

            a.buy(setupClient, setupOrder);

            equal(
                awaitFinalOrder(a, setupClient, setupOrder)
                    .status(),
                Order.Status.COMPLETED,
                "prepare final unit"
            );
        }

        until(
            () -> a.getProduct(productId).stock() == 1,
            "exactly one remaining unit"
        );

        UUID clientA = UUID.randomUUID();
        UUID clientB = UUID.randomUUID();

        UUID orderA = UUID.randomUUID();
        UUID orderB = UUID.randomUUID();

        a.connect(clientA);
        b.connect(clientB);

        a.addToCart(clientA, productId);
        b.addToCart(clientB, productId);

        ExecutorService pool =
            Executors.newFixedThreadPool(2);

        try {
            CountDownLatch start = new CountDownLatch(1);

            Future<Order> requestA = pool.submit(() -> {
                start.await();
                return a.buy(clientA, orderA);
            });

            Future<Order> requestB = pool.submit(() -> {
                start.await();
                return b.buy(clientB, orderB);
            });

            start.countDown();

            requestA.get(30, TimeUnit.SECONDS);
            requestB.get(30, TimeUnit.SECONDS);

        } finally {
            pool.shutdownNow();
        }

        Order resultA = awaitFinalOrder(a, clientA, orderA);
        Order resultB = awaitFinalOrder(b, clientB, orderB);

        List<Order.Status> statuses = List.of(
            resultA.status(),
            resultB.status()
        );

        equal(
            Collections.frequency(
                statuses, Order.Status.COMPLETED
            ),
            1,
            "exactly one successful purchase"
        );

        equal(
            Collections.frequency(
                statuses, Order.Status.REJECTED
            ),
            1,
            "exactly one rejected purchase"
        );

        until(
            () -> a.getProduct(productId).stock() == 0 &&
                  b.getProduct(productId).stock() == 0,
            "last unit sold exactly once"
        );

        for (Order result : List.of(resultA, resultB)) {
            Map<String, Integer> expected =
                result.status() == Order.Status.COMPLETED
                    ? Map.of()
                    : Map.of(productId, 1);

            until(() -> {
                Cart cart = a.getCart(result.clientId()).cart();

                return cart.items().equals(expected) &&
                       cart.pendingOrderId() == null;

            }, "correct cart after competing purchase");
        }

        pass("concurrent purchases cannot oversell stock");
    }

    static void discovery(
        String address,
        String[] ports
    ) throws Exception {

        Set<Integer> expected = new HashSet<>();

        for (String port : ports) {
            expected.add(Integer.parseInt(port));
        }

        try (ZooKeeper zk = connect(address)) {
            until(() -> {
                var endpoints = ServerDirectory.discover(zk);

                Set<Integer> actual = new HashSet<>();

                for (var endpoint : endpoints) {
                    actual.add(endpoint.port());
                }

                return actual.equals(expected) &&
                       endpoints.size() == expected.size();

            }, "expected registered servers");

            pass("server discovery: " + expected);
        }
    }

    public static void main(String[] args) throws Exception {
        switch(args[0]) {
            case "probe" -> shop(Integer.parseInt(args[1])).listProducts();
            case "rmi" -> rmi(Integer.parseInt(args[1]),Integer.parseInt(args[2]),args[3]);
            case "locks" -> locks(args[1]);
            case "hold-lock", "wait-lock" -> {
                try (ZooKeeper zk=connect(args[1]); Lock lock=Lock.acquire(zk,args[2])) {
                    if (args[0].equals("hold-lock")) {
                        System.out.println("TEST LOCK HELD");
                        new CountDownLatch(1).await();
                    } else {
                        pass("successor acquired lock after owner process was killed");
                    }
                }
            }
            case "persist" -> {
                Shop s=shop(Integer.parseInt(args[1]));
                s.connect(PERSISTENT_CART);
                until(() -> matches(s,PERSISTENT_CART,Map.of("003",1),90000),"cart after application restart");
                pass("cart persists after application servers restart");
            }
            case "participants" -> {
                int expected=Integer.parseInt(args[2]);
                try (ZooKeeper zk=connect(args[1])) {
                    until(() -> zk.getChildren(BARRIER,false).stream().filter(x->x.startsWith("participant-")).count()==expected,"barrier participant count = "+expected);
                    check(zk.exists(BARRIER+"/ready",false)==null,"barrier must still be closed");
                    pass("barrier has "+expected+" participants and no ready marker");
                }
            }
            case "queue" -> queue(args[1]);
            case "orders" -> orders(
                Integer.parseInt(args[1]),
                Integer.parseInt(args[2]),
                args[3]
            );
            case "election" -> election(
                args[1],
                Integer.parseInt(args[2]),
                Integer.parseInt(args[3])
            );
            case "pending-order" -> pendingOrder(
                args[1],
                Integer.parseInt(args[2])
            );
            case "competing-orders" -> competingOrders(
                Integer.parseInt(args[1]),
                Integer.parseInt(args[2])
            );
            case "discovery" -> discovery(
                args[1],
                Arrays.copyOfRange(args, 2, args.length)
            );
            default -> throw new IllegalArgumentException("Unknown test: "+args[0]);
        }
    }
}
