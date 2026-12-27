import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reproducible SQL benchmark comparing OFFSET pagination vs Keyset/Cursor pagination
 * on 120,000 journal_lines (60,000 balanced entries on a hot wallet).
 *
 * Run with:
 *   java -cp "<m2>/com/mysql/mysql-connector-j/9.7.0/mysql-connector-j-9.7.0.jar" scripts/BenchmarkKeyset.java
 */
public class BenchmarkKeyset {

    private static final String BASE_URL = "jdbc:mysql://127.0.0.1:3306/?useUnicode=true&characterEncoding=UTF-8&serverTimezone=UTC&allowMultiQueries=true&rewriteBatchedStatements=true";
    private static final String BENCH_DB = "payledger_bench_db";
    private static final String BENCH_URL = "jdbc:mysql://127.0.0.1:3306/" + BENCH_DB + "?useUnicode=true&characterEncoding=UTF-8&serverTimezone=UTC&rewriteBatchedStatements=true";
    private static final String USER = "root";
    private static final String PASS = "";
    private static final int TOTAL_ENTRIES = 60_000; // 120,000 journal_lines total (60k on account_id=2)
    private static final int OFFSET_DEPTH = 50_000;
    private static final int RUNS = 15;

    public static void main(String[] args) throws Exception {
        String migrationSql = Files.readString(Path.of("src/main/resources/db/migration/V1__init_payledger.sql"));

        try (Connection root = DriverManager.getConnection(BASE_URL, USER, PASS);
             Statement st = root.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + BENCH_DB);
            st.execute("CREATE DATABASE " + BENCH_DB + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        }

        try (Connection conn = DriverManager.getConnection(BENCH_URL, USER, PASS)) {
            conn.setAutoCommit(false);

            try (Statement st = conn.createStatement()) {
                for (String stmt : migrationSql.split(";")) {
                    String trimmed = stmt.trim();
                    if (!trimmed.isEmpty()) {
                        st.execute(trimmed);
                    }
                }
                conn.commit();

                st.execute("INSERT INTO ledger_accounts (code, owner_id, account_type, currency, status, balance_minor) VALUES " +
                        "('SYS_EXT', 'SYSTEM', 'EXTERNAL_SETTLEMENT', 'VND', 'ACTIVE', 0), " +
                        "('HOT_WALLET', 'user-bench', 'USER_WALLET', 'VND', 'ACTIVE', 0)");
                conn.commit();
            }

            long seedStart = System.currentTimeMillis();
            Instant baseTime = Instant.parse("2026-01-01T00:00:00Z");

            try (PreparedStatement psEntry = conn.prepareStatement(
                    "INSERT INTO journal_entries (id, reference_code, entry_type, status, description, created_at) VALUES (?, ?, 'DEPOSIT', 'POSTED', 'bench', ?)");
                 PreparedStatement psLine = conn.prepareStatement(
                    "INSERT INTO journal_lines (entry_id, account_id, direction, amount_minor, created_at) VALUES (?, ?, ?, ?, ?)")) {
                for (int i = 1; i <= TOTAL_ENTRIES; i++) {
                    Timestamp ts = Timestamp.from(baseTime.plusSeconds(i));
                    psEntry.setLong(1, i);
                    psEntry.setString(2, "BENCH-" + i);
                    psEntry.setTimestamp(3, ts);
                    psEntry.addBatch();

                    psLine.setLong(1, i);
                    psLine.setLong(2, 1L);
                    psLine.setString(3, "DEBIT");
                    psLine.setLong(4, 1_000L);
                    psLine.setTimestamp(5, ts);
                    psLine.addBatch();

                    psLine.setLong(1, i);
                    psLine.setLong(2, 2L);
                    psLine.setString(3, "CREDIT");
                    psLine.setLong(4, 1_000L);
                    psLine.setTimestamp(5, ts);
                    psLine.addBatch();

                    if (i % 5_000 == 0) {
                        psEntry.executeBatch();
                        psLine.executeBatch();
                        conn.commit();
                    }
                }
                psEntry.executeBatch();
                psLine.executeBatch();
                conn.commit();
            }

            conn.setAutoCommit(true);
            try (Statement st = conn.createStatement()) {
                st.execute("ANALYZE TABLE journal_lines");
            }
            long seedMs = System.currentTimeMillis() - seedStart;

            long totalRows;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM journal_lines")) {
                rs.next();
                totalRows = rs.getLong(1);
            }

            // Capture exact cursor right before row #50,000 from top (matching OFFSET 50000)
            Timestamp cursorTs;
            long cursorId;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT id, created_at FROM journal_lines WHERE account_id = 2 ORDER BY created_at DESC, id DESC LIMIT 1 OFFSET " + (OFFSET_DEPTH - 1))) {
                rs.next();
                cursorId = rs.getLong("id");
                cursorTs = rs.getTimestamp("created_at");
            }

            String offsetSql = "SELECT id, entry_id, direction, amount_minor, created_at FROM journal_lines " +
                    "WHERE account_id = 2 ORDER BY created_at DESC, id DESC LIMIT 20 OFFSET " + OFFSET_DEPTH;

            String keysetSql = "SELECT id, entry_id, direction, amount_minor, created_at FROM journal_lines " +
                    "WHERE account_id = 2 AND (created_at < ? OR (created_at = ? AND id < ?)) " +
                    "ORDER BY created_at DESC, id DESC LIMIT 21";

            String noIndexSql = "SELECT id, entry_id, direction, amount_minor, created_at FROM journal_lines " +
                    "IGNORE INDEX (idx_journal_lines_account_cursor) " +
                    "WHERE account_id = 2 ORDER BY created_at DESC, id DESC LIMIT 20 OFFSET " + OFFSET_DEPTH;

            // Warmup
            runQuery(conn, offsetSql, null, null);
            runQuery(conn, keysetSql, cursorTs, cursorId);
            runQuery(conn, noIndexSql, null, null);

            Stats noIndexStats = measure(conn, noIndexSql, null, null, RUNS);
            Stats offsetStats = measure(conn, offsetSql, null, null, RUNS);
            Stats keysetStats = measure(conn, keysetSql, cursorTs, cursorId, RUNS);

            System.out.println("=== BENCHMARK SUMMARY ===");
            System.out.println("Total journal_lines: " + totalRows + " (60,000 on hot account_id=2)");
            System.out.println("Seed time: " + seedMs + " ms");
            System.out.println("Cursor point: id=" + cursorId + ", created_at=" + cursorTs.toInstant());
            System.out.println();
            System.out.printf("NO_INDEX_OFFSET_50K  -> min=%.2fms  avg=%.2fms  p95=%.2fms  max=%.2fms%n",
                    noIndexStats.minMs, noIndexStats.avgMs, noIndexStats.p95Ms, noIndexStats.maxMs);
            System.out.printf("INDEX_OFFSET_50K     -> min=%.2fms  avg=%.2fms  p95=%.2fms  max=%.2fms%n",
                    offsetStats.minMs, offsetStats.avgMs, offsetStats.p95Ms, offsetStats.maxMs);
            System.out.printf("INDEX_KEYSET_50K     -> min=%.2fms  avg=%.2fms  p95=%.2fms  max=%.2fms%n",
                    keysetStats.minMs, keysetStats.avgMs, keysetStats.p95Ms, keysetStats.maxMs);
            System.out.printf("SPEEDUP (Keyset vs No-Index Offset): %.1fx%n", noIndexStats.avgMs / Math.max(0.01, keysetStats.avgMs));
            System.out.printf("SPEEDUP (Keyset vs Index Offset):    %.1fx%n", offsetStats.avgMs / Math.max(0.01, keysetStats.avgMs));
            System.out.println();

            System.out.println("=== EXPLAIN NO_INDEX_OFFSET_50K ===");
            printExplain(conn, "EXPLAIN " + noIndexSql, null, null);
            System.out.println("=== EXPLAIN INDEX_OFFSET_50K ===");
            printExplain(conn, "EXPLAIN " + offsetSql, null, null);
            System.out.println("=== EXPLAIN INDEX_KEYSET_50K ===");
            printExplain(conn, "EXPLAIN " + keysetSql, cursorTs, cursorId);
        } finally {
            if (args.length == 0 || !args[0].equals("--keep-db")) {
                try (Connection root = DriverManager.getConnection(BASE_URL, USER, PASS);
                     Statement st = root.createStatement()) {
                    st.execute("DROP DATABASE IF EXISTS " + BENCH_DB);
                }
            }
        }
    }

    private static Stats measure(Connection conn, String sql, Timestamp cursorTs, Long cursorId, int runs) throws Exception {
        List<Double> samples = new ArrayList<>(runs);
        for (int i = 0; i < runs; i++) {
            long t0 = System.nanoTime();
            runQuery(conn, sql, cursorTs, cursorId);
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            samples.add(ms);
        }
        Collections.sort(samples);
        double sum = samples.stream().mapToDouble(Double::doubleValue).sum();
        int p95Idx = Math.min(samples.size() - 1, (int) Math.ceil(samples.size() * 0.95) - 1);
        return new Stats(samples.get(0), sum / samples.size(), samples.get(p95Idx), samples.get(samples.size() - 1));
    }

    private static int runQuery(Connection conn, String sql, Timestamp cursorTs, Long cursorId) throws Exception {
        int count = 0;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (cursorTs != null && cursorId != null) {
                ps.setTimestamp(1, cursorTs);
                ps.setTimestamp(2, cursorTs);
                ps.setLong(3, cursorId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    count++;
                }
            }
        }
        return count;
    }

    private static void printExplain(Connection conn, String sql, Timestamp cursorTs, Long cursorId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (cursorTs != null && cursorId != null) {
                ps.setTimestamp(1, cursorTs);
                ps.setTimestamp(2, cursorTs);
                ps.setLong(3, cursorId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                int cols = rs.getMetaData().getColumnCount();
                StringBuilder hdr = new StringBuilder();
                for (int c = 1; c <= cols; c++) {
                    hdr.append(rs.getMetaData().getColumnLabel(c)).append(" | ");
                }
                System.out.println(hdr);
                while (rs.next()) {
                    StringBuilder row = new StringBuilder();
                    for (int c = 1; c <= cols; c++) {
                        row.append(rs.getString(c)).append(" | ");
                    }
                    System.out.println(row);
                }
            }
        }
        System.out.println();
    }

    record Stats(double minMs, double avgMs, double p95Ms, double maxMs) {
    }
}
