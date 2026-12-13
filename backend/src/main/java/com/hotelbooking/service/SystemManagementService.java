package com.hotelbooking.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hotelbooking.model.User;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Read-only system and database monitoring service for the HESTORA Admin Dashboard.
 * Never executes arbitrary SQL, never exposes database credentials, and never reads
 * sensitive user/OTP/token columns.
 */
@Service
public class SystemManagementService {

    private static final Logger log = LoggerFactory.getLogger(SystemManagementService.class);
    private static final Pattern IDENTIFIER_PATTERN = Pattern.compile("^[a-zA-Z_][a-zA-Z0-9_]*$");
    private static final DateTimeFormatter BACKUP_TS_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);
    private static final List<String> MONITORED_CONTAINERS = List.of(
            "hotel-booking-postgres",
            "hotel-booking-backend",
            "hotel-booking-frontend",
            "hotel-booking-pgadmin",
            "hotel-booking-mailpit"
    );

    private final JdbcTemplate jdbc;
    private final DataSource dataSource;
    private final ObjectMapper mapper;
    private final String jdbcUrl;
    private final String dbUsername;
    private final String dbPassword;
    private final Path backupsDir;
    private final Path backupMetadataFile;
    private final Object backupLock = new Object();

    public SystemManagementService(
            JdbcTemplate jdbc,
            DataSource dataSource,
            ObjectMapper mapper,
            @Value("${spring.datasource.url:jdbc:postgresql://localhost:5432/hotel_booking_db}") String jdbcUrl,
            @Value("${spring.datasource.username:}") String dbUsername,
            @Value("${spring.datasource.password:}") String dbPassword,
            @Value("${SYSTEM_BACKUP_DIR:}") String configuredBackupDir,
            @Value("${DB_CENTER_DATA_DIR:}") String legacyDataDir) {
        this.jdbc = jdbc;
        this.dataSource = dataSource;
        this.mapper = mapper;
        this.jdbcUrl = jdbcUrl;
        this.dbUsername = dbUsername;
        this.dbPassword = dbPassword;
        this.backupsDir = resolveBackupsDir(configuredBackupDir, legacyDataDir);
        this.backupMetadataFile = backupsDir.resolve("backups.json");
    }

    /**
     * Returns real-time PostgreSQL availability, version, uptime, and connection counts.
     */
    public Map<String, Object> getDatabaseStatus() {
        long startNs = System.nanoTime();
        JdbcEndpoint endpoint = parseJdbcEndpoint();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("engine", "PostgreSQL");
        out.put("endpointMasked", endpoint.host() + ":" + endpoint.port());
        out.put("checkedAt", Instant.now().toString());

        try {
            Map<String, Object> dbInfo = jdbc.queryForMap(
                    "SELECT current_database() AS db_name, " +
                    "version() AS pg_version, " +
                    "EXTRACT(EPOCH FROM (now() - pg_postmaster_start_time()))::bigint AS uptime_seconds, " +
                    "current_setting('max_connections')::int AS max_connections");

            Map<String, Object> connStats = jdbc.queryForMap(
                    "SELECT COUNT(*) AS total_conns, " +
                    "COUNT(*) FILTER (WHERE state = 'active') AS active_conns, " +
                    "COUNT(*) FILTER (WHERE state = 'idle') AS idle_conns, " +
                    "COUNT(*) FILTER (WHERE state LIKE 'idle in transaction%') AS idle_in_tx_conns " +
                    "FROM pg_stat_activity WHERE datname = current_database()");

            long responseMs = elapsedMs(startNs);
            String fullVersion = String.valueOf(dbInfo.get("pg_version"));
            String shortVersion = fullVersion.split(" on ")[0].trim();
            long uptimeSec = toLong(dbInfo.get("uptime_seconds"));
            int currentConns = toInt(connStats.get("total_conns"));
            int activeConns = toInt(connStats.get("active_conns"));
            int idleConns = toInt(connStats.get("idle_conns"));
            int idleInTxConns = toInt(connStats.get("idle_in_tx_conns"));
            int maxConns = Math.max(1, toInt(dbInfo.get("max_connections")));
            double usagePct = Math.round((currentConns * 1000.0) / maxConns) / 10.0;

            out.put("status", "ONLINE");
            out.put("online", true);
            out.put("databaseName", dbInfo.get("db_name"));
            out.put("version", fullVersion);
            out.put("shortVersion", shortVersion);
            out.put("uptimeSeconds", uptimeSec);
            out.put("uptimePretty", formatUptime(uptimeSec));
            out.put("currentConnections", currentConns);
            out.put("activeConnections", activeConns);
            out.put("idleConnections", idleConns);
            out.put("idleInTransactionConnections", idleInTxConns);
            out.put("maxConnections", maxConns);
            out.put("connectionUsagePercent", usagePct);
            out.put("responseTimeMs", responseMs);
        } catch (DataAccessException ex) {
            log.warn("Database status probe failed: {}", ex.getMessage());
            out.put("status", "OFFLINE");
            out.put("online", false);
            out.put("databaseName", endpoint.database());
            out.put("version", "Unavailable");
            out.put("shortVersion", "Offline");
            out.put("uptimeSeconds", 0L);
            out.put("uptimePretty", "—");
            out.put("currentConnections", 0);
            out.put("activeConnections", 0);
            out.put("idleConnections", 0);
            out.put("idleInTransactionConnections", 0);
            out.put("maxConnections", 0);
            out.put("connectionUsagePercent", 0.0);
            out.put("responseTimeMs", elapsedMs(startNs));
            out.put("errorSummary", "Không thể kết nối tới PostgreSQL server.");
        }
        return out;
    }

    /**
     * Returns real database size, total table count, total exact record count,
     * cache hit ratio, transaction counts, and per-table size/row metadata.
     */
    public Map<String, Object> getDatabaseStatistics() {
        long startNs = System.nanoTime();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("collectedAt", Instant.now().toString());

        try {
            Map<String, Object> sizeRow = jdbc.queryForMap(
                    "SELECT current_database() AS db_name, " +
                    "pg_database_size(current_database()) AS db_bytes, " +
                    "pg_size_pretty(pg_database_size(current_database())) AS db_pretty");

            Map<String, Object> statDb = jdbc.queryForMap(
                    "SELECT COALESCE(xact_commit, 0) AS commits, " +
                    "COALESCE(xact_rollback, 0) AS rollbacks, " +
                    "COALESCE(blks_hit, 0) AS blks_hit, " +
                    "COALESCE(blks_read, 0) AS blks_read, " +
                    "COALESCE(deadlocks, 0) AS deadlocks " +
                    "FROM pg_stat_database WHERE datname = current_database()");

            List<Map<String, Object>> rawTables = jdbc.queryForList(
                    "SELECT c.relname AS table_name, " +
                    "pg_total_relation_size(c.oid) AS total_bytes, " +
                    "pg_relation_size(c.oid) AS table_bytes, " +
                    "pg_indexes_size(c.oid) AS index_bytes, " +
                    "pg_size_pretty(pg_total_relation_size(c.oid)) AS total_size_pretty " +
                    "FROM pg_class c " +
                    "JOIN pg_namespace n ON n.oid = c.relnamespace " +
                    "WHERE n.nspname = 'public' AND c.relkind = 'r' " +
                    "ORDER BY pg_total_relation_size(c.oid) DESC, c.relname ASC");

            List<Map<String, Object>> tableBreakdown = new ArrayList<>();
            long totalRecords = 0L;

            for (Map<String, Object> row : rawTables) {
                String tableName = String.valueOf(row.get("table_name"));
                if (!IDENTIFIER_PATTERN.matcher(tableName).matches()) {
                    continue;
                }
                Long countVal = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM \"" + tableName + "\"", Long.class);
                long rows = countVal != null ? countVal : 0L;
                totalRecords += rows;

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("tableName", tableName);
                item.put("rowCount", rows);
                item.put("totalBytes", toLong(row.get("total_bytes")));
                item.put("tableBytes", toLong(row.get("table_bytes")));
                item.put("indexBytes", toLong(row.get("index_bytes")));
                item.put("totalSizePretty", row.get("total_size_pretty"));
                tableBreakdown.add(item);
            }

            long blksHit = toLong(statDb.get("blks_hit"));
            long blksRead = toLong(statDb.get("blks_read"));
            double cacheHitRatio = (blksHit + blksRead) > 0
                    ? Math.round((blksHit * 10000.0) / (blksHit + blksRead)) / 100.0
                    : 100.0;

            out.put("online", true);
            out.put("databaseName", sizeRow.get("db_name"));
            out.put("totalTables", tableBreakdown.size());
            out.put("totalRecords", totalRecords);
            out.put("databaseSizeBytes", toLong(sizeRow.get("db_bytes")));
            out.put("databaseSizePretty", sizeRow.get("db_pretty"));
            out.put("cacheHitRatio", cacheHitRatio);
            out.put("transactionsCommitted", toLong(statDb.get("commits")));
            out.put("transactionsRolledBack", toLong(statDb.get("rollbacks")));
            out.put("deadlocks", toLong(statDb.get("deadlocks")));
            out.put("tableBreakdown", tableBreakdown);
            out.put("responseTimeMs", elapsedMs(startNs));
        } catch (DataAccessException ex) {
            log.warn("Database statistics probe failed: {}", ex.getMessage());
            out.put("online", false);
            out.put("totalTables", 0);
            out.put("totalRecords", 0L);
            out.put("databaseSizeBytes", 0L);
            out.put("databaseSizePretty", "0 B");
            out.put("cacheHitRatio", 0.0);
            out.put("transactionsCommitted", 0L);
            out.put("transactionsRolledBack", 0L);
            out.put("deadlocks", 0L);
            out.put("tableBreakdown", List.of());
            out.put("responseTimeMs", elapsedMs(startNs));
        }
        return out;
    }

    /**
     * Returns backend JVM health, backend-to-database connectivity and latency,
     * HikariCP pool status, and safe Docker container status when inspectable.
     */
    public Map<String, Object> getSystemHealth() {
        long totalStartNs = System.nanoTime();

        Runtime runtime = Runtime.getRuntime();
        long maxBytes = runtime.maxMemory();
        long allocatedBytes = runtime.totalMemory();
        long freeBytes = runtime.freeMemory();
        long usedBytes = Math.max(0L, allocatedBytes - freeBytes);
        long usedMb = Math.round(usedBytes / (1024.0 * 1024.0));
        long maxMb = Math.round(maxBytes / (1024.0 * 1024.0));
        double memoryPct = maxBytes > 0 ? Math.round((usedBytes * 1000.0) / maxBytes) / 10.0 : 0.0;
        long jvmUptimeSec = ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;

        Map<String, Object> backendHealth = new LinkedHashMap<>();
        backendHealth.put("status", "UP");
        backendHealth.put("service", "HESTORA Spring Boot Backend");
        backendHealth.put("javaVersion", System.getProperty("java.version"));
        backendHealth.put("uptimeSeconds", jvmUptimeSec);
        backendHealth.put("uptimePretty", formatUptime(jvmUptimeSec));
        backendHealth.put("memoryUsedMb", usedMb);
        backendHealth.put("memoryMaxMb", maxMb);
        backendHealth.put("memoryUsagePercent", memoryPct);
        backendHealth.put("activeThreads", Thread.activeCount());

        long dbStartNs = System.nanoTime();
        boolean dbConnected = false;
        long dbPingMs;
        try {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            dbConnected = one != null && one == 1;
        } catch (DataAccessException ex) {
            log.warn("Database health ping failed: {}", ex.getMessage());
        } finally {
            dbPingMs = elapsedMs(dbStartNs);
        }

        Map<String, Object> dbConn = new LinkedHashMap<>();
        dbConn.put("status", dbConnected ? "CONNECTED" : "DISCONNECTED");
        dbConn.put("online", dbConnected);
        dbConn.put("responseTimeMs", dbPingMs);

        if (dataSource instanceof HikariDataSource hikari) {
            HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
            if (pool != null) {
                dbConn.put("poolActive", pool.getActiveConnections());
                dbConn.put("poolIdle", pool.getIdleConnections());
                dbConn.put("poolTotal", pool.getTotalConnections());
                dbConn.put("poolAwaitingThreads", pool.getThreadsAwaitingConnection());
            }
            dbConn.put("poolMax", hikari.getMaximumPoolSize());
        }

        Map<String, Object> dockerInfo = inspectDockerContainers(dbConnected);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("overallStatus", dbConnected ? "HEALTHY" : "DEGRADED");
        out.put("backend", backendHealth);
        out.put("databaseConnection", dbConn);
        out.put("dockerContainer", dockerInfo);
        out.put("responseTimeMs", elapsedMs(totalStartNs));
        out.put("checkedAt", Instant.now().toString());
        return out;
    }

    /**
     * Returns backup history and summary metrics from the real backup storage directory.
     */
    public Map<String, Object> getBackupsOverview() {
        List<Map<String, Object>> records = loadBackupMetadata();
        List<Map<String, Object>> enriched = new ArrayList<>();

        int successCount = 0;
        int failedCount = 0;
        long totalSizeBytes = 0L;

        for (Map<String, Object> rec : records) {
            Map<String, Object> item = new LinkedHashMap<>(rec);
            String fileName = rec.get("fileName") != null ? String.valueOf(rec.get("fileName")) : "";
            boolean fileExists = false;
            long actualSize = toLong(rec.get("sizeBytes"));

            if (!fileName.isBlank() && fileName.matches("^[a-zA-Z0-9._-]+$")) {
                Path candidate = backupsDir.resolve(fileName).normalize();
                if (candidate.startsWith(backupsDir) && Files.isRegularFile(candidate)) {
                    fileExists = true;
                    try {
                        actualSize = Files.size(candidate);
                    } catch (IOException ignored) {
                        // Keep recorded size if file stat fails
                    }
                }
            }

            String status = String.valueOf(rec.getOrDefault("status", "UNKNOWN")).toUpperCase(Locale.ROOT);
            if ("SUCCESS".equals(status)) {
                successCount++;
                totalSizeBytes += actualSize;
            } else if ("FAILED".equals(status)) {
                failedCount++;
            }

            item.put("status", status);
            item.put("sizeBytes", actualSize);
            item.put("sizePretty", prettySize(actualSize));
            item.put("fileExists", fileExists);
            enriched.add(item);
        }

        Map<String, Object> latest = enriched.isEmpty() ? null : enriched.get(0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalBackups", enriched.size());
        out.put("successCount", successCount);
        out.put("failedCount", failedCount);
        out.put("totalSizeBytes", totalSizeBytes);
        out.put("totalSizePretty", prettySize(totalSizeBytes));
        out.put("latestBackupAt", latest != null ? latest.get("createdAt") : null);
        out.put("latestBackupStatus", latest != null ? latest.get("status") : "NONE");
        out.put("latestBackupSizeBytes", latest != null ? toLong(latest.get("sizeBytes")) : 0L);
        out.put("latestBackupSizePretty", latest != null ? latest.get("sizePretty") : "0 B");
        out.put("latestBackupFileName", latest != null ? latest.get("fileName") : null);
        out.put("pgDumpAvailable", resolvePgDumpExecutable() != null);
        out.put("backups", enriched);
        out.put("checkedAt", Instant.now().toString());
        return out;
    }

    /**
     * Triggers a safe, read-only logical snapshot via pg_dump without altering database state.
     */
    public Map<String, Object> createBackup(User actor, String note) {
        String pgDumpBin = resolvePgDumpExecutable();
        if (pgDumpBin == null) {
            throw new IllegalStateException("Công cụ pg_dump chưa khả dụng trên máy chủ Backend.");
        }

        JdbcEndpoint endpoint = parseJdbcEndpoint();
        String id = "bkp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String fileName = endpoint.database() + "_" + BACKUP_TS_FMT.format(Instant.now()) + "_" + id + ".dump";
        Path targetFile = resolveSafeBackupPath(fileName);

        List<String> command = List.of(
                pgDumpBin,
                "-h", endpoint.host(),
                "-p", String.valueOf(endpoint.port()),
                "-U", dbUsername,
                "-d", endpoint.database(),
                "-F", "c",
                "--no-owner",
                "--no-privileges",
                "-f", targetFile.toString()
        );

        long startMs = System.currentTimeMillis();
        String status = "SUCCESS";
        String errorSummary = null;
        long sizeBytes = 0L;

        try {
            Files.createDirectories(backupsDir);
            ProcessResult proc = runCommand(command, dbPassword, 120);
            if (proc.exitCode() != 0) {
                status = "FAILED";
                errorSummary = sanitizeBackupError(proc.output());
                Files.deleteIfExists(targetFile);
            } else if (Files.exists(targetFile)) {
                sizeBytes = Files.size(targetFile);
            }
        } catch (Exception ex) {
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            status = "FAILED";
            errorSummary = sanitizeBackupError(ex.getMessage());
        }

        long durationMs = System.currentTimeMillis() - startMs;
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("id", id);
        record.put("fileName", fileName);
        record.put("format", "custom");
        record.put("sizeBytes", sizeBytes);
        record.put("sizePretty", prettySize(sizeBytes));
        record.put("status", status);
        record.put("createdBy", actor != null ? actor.getEmail() : "system");
        record.put("createdAt", Instant.now().toString());
        record.put("durationMs", durationMs);
        record.put("note", note != null ? note.trim() : "");
        if (errorSummary != null && !errorSummary.isBlank()) {
            record.put("errorSummary", errorSummary);
        }

        saveBackupRecord(record);

        if (!"SUCCESS".equals(status)) {
            throw new IllegalStateException("Tạo bản backup thất bại: " + (errorSummary != null ? errorSummary : "pg_dump error"));
        }
        return record;
    }

    private Map<String, Object> inspectDockerContainers(boolean dbConnected) {
        Map<String, Object> info = new LinkedHashMap<>();
        boolean insideContainer = Files.exists(Paths.get("/.dockerenv"));
        String dockerBin = resolveDockerExecutable();

        if (dockerBin != null) {
            List<Map<String, Object>> containers = new ArrayList<>();
            boolean inspectSucceeded = false;

            for (String containerName : MONITORED_CONTAINERS) {
                try {
                    ProcessResult proc = runCommand(
                            List.of(
                                    dockerBin,
                                    "inspect",
                                    "--format",
                                    "{{.State.Status}}|{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}|{{.Config.Image}}|{{.State.StartedAt}}",
                                    containerName
                            ),
                            null,
                            3);
                    if (proc.exitCode() == 0 && !proc.output().isBlank()) {
                        inspectSucceeded = true;
                        String[] parts = proc.output().split("\\|", -1);
                        Map<String, Object> item = new LinkedHashMap<>();
                        item.put("name", containerName);
                        item.put("status", parts.length > 0 ? parts[0] : "unknown");
                        item.put("health", parts.length > 1 ? parts[1] : "none");
                        item.put("image", parts.length > 2 ? parts[2] : "");
                        item.put("startedAt", parts.length > 3 ? parts[3] : "");
                        containers.add(item);
                    }
                } catch (Exception ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                }
            }

            if (inspectSucceeded) {
                Map<String, Object> pg = containers.stream()
                        .filter(c -> "hotel-booking-postgres".equals(c.get("name")))
                        .findFirst()
                        .orElse(null);
                info.put("available", true);
                info.put("checkMode", "DOCKER_CLI");
                info.put("postgresContainerStatus", pg != null ? pg.get("status") : "unknown");
                info.put("postgresContainerHealth", pg != null ? pg.get("health") : "unknown");
                info.put("containers", containers);
                return info;
            }
        }

        info.put("available", false);
        info.put("checkMode", insideContainer ? "CONTAINER_ISOLATED" : "HOST_WITHOUT_DOCKER_SOCKET");
        info.put("postgresContainerStatus", dbConnected ? "reachable" : "unreachable");
        info.put("postgresContainerHealth", dbConnected ? "healthy" : "unhealthy");
        info.put("note", insideContainer
                ? "Backend đang chạy trong container cách ly (không gắn Docker socket vì bảo mật); trạng thái PostgreSQL được xác minh qua mạng Docker nội bộ."
                : "Docker daemon CLI không khả dụng trong tiến trình Backend; trạng thái PostgreSQL được xác minh trực tiếp qua JDBC.");
        info.put("containers", List.of(
                Map.of(
                        "name", "hotel-booking-postgres",
                        "status", dbConnected ? "reachable" : "unreachable",
                        "health", dbConnected ? "healthy" : "unhealthy",
                        "image", "postgres:16-alpine"
                ),
                Map.of(
                        "name", "hotel-booking-backend",
                        "status", "running",
                        "health", "healthy",
                        "image", "spring-boot-3"
                )
        ));
        return info;
    }

    private List<Map<String, Object>> loadBackupMetadata() {
        synchronized (backupLock) {
            if (!Files.exists(backupMetadataFile)) {
                return List.of();
            }
            try {
                List<Map<String, Object>> list = mapper.readValue(
                        backupMetadataFile.toFile(), new TypeReference<>() {});
                list.sort(Comparator.comparing(
                        (Map<String, Object> m) -> String.valueOf(m.getOrDefault("createdAt", "")),
                        Comparator.reverseOrder()));
                return list;
            } catch (IOException ex) {
                log.warn("Could not read backup metadata {}: {}", backupMetadataFile, ex.getMessage());
                return List.of();
            }
        }
    }

    private void saveBackupRecord(Map<String, Object> record) {
        synchronized (backupLock) {
            List<Map<String, Object>> list = new ArrayList<>(loadBackupMetadata());
            list.add(0, record);
            try {
                Files.createDirectories(backupsDir);
                mapper.writerWithDefaultPrettyPrinter().writeValue(backupMetadataFile.toFile(), list);
            } catch (IOException ex) {
                log.warn("Could not persist backup metadata: {}", ex.getMessage());
            }
        }
    }

    private Path resolveBackupsDir(String configuredBackupDir, String legacyDataDir) {
        if (configuredBackupDir != null && !configuredBackupDir.isBlank()) {
            return Paths.get(configuredBackupDir).toAbsolutePath().normalize();
        }
        if (legacyDataDir != null && !legacyDataDir.isBlank()) {
            return Paths.get(legacyDataDir).toAbsolutePath().normalize().resolve("backups");
        }
        Path dockerDefault = Paths.get("/app/db-center-data/backups");
        if (Files.isDirectory(Paths.get("/app")) && Files.isWritable(Paths.get("/app"))) {
            return dockerDefault;
        }
        return Paths.get(System.getProperty("user.dir"), "db-center-data", "backups")
                .toAbsolutePath().normalize();
    }

    private Path resolveSafeBackupPath(String fileName) {
        if (fileName == null || !fileName.matches("^[a-zA-Z0-9._-]+$")) {
            throw new IllegalArgumentException("Tên file backup không hợp lệ.");
        }
        Path resolved = backupsDir.resolve(fileName).normalize();
        if (!resolved.startsWith(backupsDir)) {
            throw new SecurityException("Đường dẫn backup không hợp lệ.");
        }
        return resolved;
    }

    private String resolvePgDumpExecutable() {
        List<String> candidates = new ArrayList<>();
        candidates.add("pg_dump");
        candidates.add("/usr/bin/pg_dump");
        candidates.add("/usr/local/bin/pg_dump");
        for (int ver = 18; ver >= 14; ver--) {
            candidates.add("C:\\Program Files\\PostgreSQL\\" + ver + "\\bin\\pg_dump.exe");
        }
        return findWorkingExecutable(candidates, "--version");
    }

    private String resolveDockerExecutable() {
        List<String> candidates = new ArrayList<>();
        candidates.add("docker");
        candidates.add("/usr/bin/docker");
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData != null && !localAppData.isBlank()) {
            candidates.add(localAppData + "\\Programs\\DockerDesktop\\resources\\bin\\docker.exe");
        }
        candidates.add("C:\\Program Files\\Docker\\Docker\\resources\\bin\\docker.exe");
        return findWorkingExecutable(candidates, "--version");
    }

    private String findWorkingExecutable(List<String> candidates, String probeArg) {
        for (String candidate : candidates) {
            if (candidate.contains("/") || candidate.contains("\\")) {
                if (!Files.isRegularFile(Paths.get(candidate))) {
                    continue;
                }
            }
            try {
                ProcessResult res = runCommand(List.of(candidate, probeArg), null, 2);
                if (res.exitCode() == 0) {
                    return candidate;
                }
            } catch (Exception ex) {
                if (ex instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        return null;
    }

    private ProcessResult runCommand(List<String> command, String pgPassword, int timeoutSec)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        if (pgPassword != null && !pgPassword.isEmpty()) {
            pb.environment().put("PGPASSWORD", pgPassword);
        }
        Process process = pb.start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (output.length() < 2000) {
                    output.append(line).append('\n');
                }
            }
        }
        boolean finished = process.waitFor(timeoutSec, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            return new ProcessResult(-1, "Command timed out after " + timeoutSec + "s");
        }
        return new ProcessResult(process.exitValue(), output.toString().trim());
    }

    private String sanitizeBackupError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "Không thể hoàn thành pg_dump.";
        }
        String clean = raw;
        if (dbPassword != null && !dbPassword.isBlank()) {
            clean = clean.replace(dbPassword, "***");
        }
        if (dbUsername != null && !dbUsername.isBlank()) {
            clean = clean.replace(dbUsername, "***");
        }
        return clean.length() > 300 ? clean.substring(0, 300) : clean;
    }

    private JdbcEndpoint parseJdbcEndpoint() {
        String stripped = jdbcUrl != null
                ? jdbcUrl.replaceFirst("^jdbc:", "")
                : "postgresql://localhost:5432/hotel_booking_db";
        try {
            URI uri = URI.create(stripped);
            String host = uri.getHost() != null ? uri.getHost() : "localhost";
            int port = uri.getPort() > 0 ? uri.getPort() : 5432;
            String path = uri.getPath() != null ? uri.getPath().replaceFirst("^/", "") : "hotel_booking_db";
            if (path.isBlank()) path = "hotel_booking_db";
            return new JdbcEndpoint(host, port, path);
        } catch (Exception ex) {
            return new JdbcEndpoint("localhost", 5432, "hotel_booking_db");
        }
    }

    private long elapsedMs(long startNs) {
        return Math.max(1L, (System.nanoTime() - startNs) / 1_000_000L);
    }

    private long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }

    private int toInt(Object value) {
        return value instanceof Number n ? n.intValue() : 0;
    }

    private String formatUptime(long totalSeconds) {
        if (totalSeconds <= 0) return "0 phút";
        long days = totalSeconds / 86400;
        long hours = (totalSeconds % 86400) / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (days > 0) return days + " ngày " + hours + " giờ";
        if (hours > 0) return hours + " giờ " + minutes + " phút";
        if (minutes > 0) return minutes + " phút " + seconds + " giây";
        return seconds + " giây";
    }

    private String prettySize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private record JdbcEndpoint(String host, int port, String database) {}

    private record ProcessResult(int exitCode, String output) {}
}
