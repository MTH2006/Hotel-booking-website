package com.hotelbooking.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class SystemManagementServiceTest {

    @TempDir
    Path tempDir;

    private JdbcTemplate jdbc;
    private DataSource dataSource;
    private ObjectMapper mapper;
    private SystemManagementService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        dataSource = mock(DataSource.class);
        mapper = new ObjectMapper();
        service = new SystemManagementService(
                jdbc,
                dataSource,
                mapper,
                "jdbc:postgresql://postgres:5432/hotel_booking_db",
                "hotel_user",
                "super_secret_db_password",
                tempDir.toString(),
                ""
        );
    }

    @Test
    void databaseStatusReportsOnlineMetricsWithoutExposingCredentials() {
        when(jdbc.queryForMap(contains("pg_postmaster_start_time"))).thenReturn(Map.of(
                "db_name", "hotel_booking_db",
                "pg_version", "PostgreSQL 16.6 on x86_64-pc-linux-musl",
                "uptime_seconds", 3665L,
                "max_connections", 100
        ));
        when(jdbc.queryForMap(contains("pg_stat_activity"))).thenReturn(Map.of(
                "total_conns", 8,
                "active_conns", 2,
                "idle_conns", 6,
                "idle_in_tx_conns", 0
        ));

        Map<String, Object> res = service.getDatabaseStatus();
        String serialized = res.toString();

        assertEquals("ONLINE", res.get("status"));
        assertEquals(true, res.get("online"));
        assertEquals("PostgreSQL 16.6", res.get("shortVersion"));
        assertEquals(8, res.get("currentConnections"));
        assertEquals(100, res.get("maxConnections"));
        assertEquals("postgres:5432", res.get("endpointMasked"));
        assertFalse(serialized.contains("super_secret_db_password"));
        assertFalse(serialized.contains("hotel_user"));
    }

    @Test
    void databaseStatusHandlesOfflineDatabaseGracefully() {
        when(jdbc.queryForMap(anyString()))
                .thenThrow(new DataAccessResourceFailureException("Connection refused"));

        Map<String, Object> res = service.getDatabaseStatus();

        assertEquals("OFFLINE", res.get("status"));
        assertEquals(false, res.get("online"));
        assertEquals(0, res.get("currentConnections"));
    }

    @Test
    void databaseStatisticsAggregatesExactTableCountsAndSizes() {
        when(jdbc.queryForMap(contains("pg_database_size"))).thenReturn(Map.of(
                "db_name", "hotel_booking_db",
                "db_bytes", 12582912L,
                "db_pretty", "12 MB"
        ));
        when(jdbc.queryForMap(contains("pg_stat_database"))).thenReturn(Map.of(
                "commits", 1200L,
                "rollbacks", 3L,
                "blks_hit", 9800L,
                "blks_read", 200L,
                "deadlocks", 0L
        ));
        when(jdbc.queryForList(contains("pg_total_relation_size"))).thenReturn(List.of(
                Map.of(
                        "table_name", "bookings",
                        "total_bytes", 65536L,
                        "table_bytes", 32768L,
                        "index_bytes", 32768L,
                        "total_size_pretty", "64 kB"
                ),
                Map.of(
                        "table_name", "users",
                        "total_bytes", 49152L,
                        "table_bytes", 16384L,
                        "index_bytes", 32768L,
                        "total_size_pretty", "48 kB"
                )
        ));
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM \"bookings\""), eq(Long.class))).thenReturn(15L);
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM \"users\""), eq(Long.class))).thenReturn(6L);

        Map<String, Object> res = service.getDatabaseStatistics();

        assertEquals(true, res.get("online"));
        assertEquals(2, res.get("totalTables"));
        assertEquals(21L, res.get("totalRecords"));
        assertEquals("12 MB", res.get("databaseSizePretty"));
        assertEquals(98.0, res.get("cacheHitRatio"));
    }

    @Test
    void backupsOverviewReadsRealMetadataAndChecksFilesOnDisk() throws Exception {
        Path dumpFile = tempDir.resolve("hotel_booking_db_20261213_080000_bkp_1.dump");
        Files.write(dumpFile, new byte[2048]);
        Files.writeString(tempDir.resolve("backups.json"), """
                [
                  {
                    "id": "bkp_1",
                    "fileName": "hotel_booking_db_20261213_080000_bkp_1.dump",
                    "format": "custom",
                    "sizeBytes": 1024,
                    "status": "SUCCESS",
                    "createdBy": "admin@hotelbooking.com",
                    "createdAt": "2026-12-13T08:00:00Z",
                    "durationMs": 320,
                    "note": "Daily snapshot"
                  },
                  {
                    "id": "bkp_0",
                    "fileName": "hotel_booking_db_20261212_080000_bkp_0.dump",
                    "format": "custom",
                    "sizeBytes": 0,
                    "status": "FAILED",
                    "createdBy": "admin@hotelbooking.com",
                    "createdAt": "2026-12-12T08:00:00Z",
                    "durationMs": 50,
                    "note": "Test failure"
                  }
                ]
                """);

        Map<String, Object> res = service.getBackupsOverview();

        assertEquals(2, res.get("totalBackups"));
        assertEquals(1, res.get("successCount"));
        assertEquals(1, res.get("failedCount"));
        assertEquals("SUCCESS", res.get("latestBackupStatus"));
        assertEquals(2048L, res.get("latestBackupSizeBytes"));
        assertEquals("2.0 KB", res.get("latestBackupSizePretty"));
    }
}
