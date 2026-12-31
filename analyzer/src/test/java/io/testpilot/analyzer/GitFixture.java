package io.testpilot.analyzer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * A real git repository in a temporary folder. {@link #record} builds an update record with the
 * same git commands as the GitHub Action (action/testpilot.py).
 */
final class GitFixture {

    final Path dir;

    GitFixture(Path dir) throws Exception {
        this.dir = dir;
        git("init", "-q", "-b", "main");
        git("config", "user.email", "dev@example.com");
        git("config", "user.name", "Dev");
    }

    GitFixture write(String path, String content) throws IOException {
        Path p = dir.resolve(path);
        Files.createDirectories(p.getParent() == null ? dir : p.getParent());
        Files.writeString(p, content);
        return this;
    }

    GitFixture delete(String path) throws IOException {
        Files.delete(dir.resolve(path));
        return this;
    }

    String commit(String message) throws Exception {
        git("add", "-A");
        git("commit", "-q", "-m", message);
        return git("rev-parse", "HEAD").strip();
    }

    UpdateRecord record(String before, String after) throws Exception {
        String diff = git("diff", "--no-color", "-U0", "-M", before, after);
        Map<String, String> files = new LinkedHashMap<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".java")).toList()) {
                files.put(dir.relativize(p).toString(), Files.readString(p));
            }
        }
        return new UpdateRecord(UpdateRecord.SCHEMA, "dev/shop", "main", before, after, Map.of(),
                new UpdateRecord.Git(git("log", "--format=%H%x1f%P%x1f%an%x1f%ae%x1f%aI%x1f%s%x1e", before + ".." + after),
                        git("diff", "--name-status", "-M", before, after), diff, Map.of()),
                "maven", List.of("pom.xml"), files);
    }

    String git(String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>(List.of("git", "-C", dir.toString()));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (p.waitFor() != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + ": " + out);
        }
        return out;
    }

    /** A small shop: OrderService uses Order and MoneyMath; PaymentService uses neither. */
    static GitFixture shop(Path dir) throws Exception {
        GitFixture g = new GitFixture(dir);
        g.write("pom.xml", "<project/>\n");
        g.write("README.md", "# shop\n");
        g.write("src/main/java/shop/Order.java", """
                package shop;

                public class Order {
                    private final long amount;

                    public Order(long amount) {
                        this.amount = amount;
                    }

                    public long amount() {
                        return amount;
                    }
                }
                """);
        g.write("src/main/java/shop/MoneyMath.java", """
                package shop;

                public final class MoneyMath {
                    public static long withTax(long amount) {
                        return amount + amount / 10;
                    }
                }
                """);
        g.write("src/main/java/shop/OrderService.java", """
                package shop;

                import java.util.List;

                /** Order totals. */
                public class OrderService {
                    public long total(List<Order> orders) {
                        long sum = 0;
                        for (Order o : orders) {
                            sum += o.amount();
                        }
                        return MoneyMath.withTax(sum);
                    }

                    public int count(List<Order> orders) {
                        return orders.size();
                    }
                }
                """);
        g.write("src/main/java/shop/PaymentService.java", """
                package shop;

                public class PaymentService {
                    public boolean settle(long amount) {
                        return amount > 0;
                    }
                }
                """);
        g.write("src/test/java/shop/OrderServiceTest.java", """
                package shop;

                import org.junit.jupiter.api.Test;
                import java.util.List;
                import static org.junit.jupiter.api.Assertions.assertEquals;

                class OrderServiceTest {
                    @Test
                    void totalsWithTax() {
                        assertEquals(110, new OrderService().total(List.of(new Order(100))));
                    }
                }
                """);
        g.write("src/test/java/shop/PaymentServiceTest.java", """
                package shop;

                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.assertTrue;

                class PaymentServiceTest {
                    @Test
                    void settles() {
                        assertTrue(new PaymentService().settle(5));
                    }
                }
                """);
        return g;
    }
}
