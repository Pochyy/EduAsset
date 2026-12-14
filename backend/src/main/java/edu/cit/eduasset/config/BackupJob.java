package edu.cit.eduasset.config;

import edu.cit.eduasset.common.AuditLogService;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Nightly database backup (NFR-R4; SDD section 7.3: "a nightly pg_dump is taken by a scheduled job
 * and kept for 30 days, with a monthly restore test"). The Supabase Free plan keeps no backups of
 * its own.
 *
 * <p>Off unless {@code eduasset.backup.enabled=true} ({@code BACKUP_ENABLED}), because it needs the
 * {@code pg_dump} program (version 17 or newer, matching the server) on the machine that runs the
 * backend. It reads the same connection settings as the application ({@code DB_URL},
 * {@code DB_USERNAME}, {@code DB_PASSWORD}); the password is passed to {@code pg_dump} through its
 * environment ({@code PGPASSWORD}) and never logged. Each run writes one custom-format dump
 * ({@code eduasset-YYYYMMDD-HHmm.dump}) to {@code eduasset.backup.dir}, deletes dumps older than
 * {@code eduasset.backup.retention-days}, and records the outcome in the audit log. The monthly
 * restore test is described in {@code docs/BACKUP.md}.
 */
@Component
@ConditionalOnProperty(prefix = "eduasset.backup", name = "enabled", havingValue = "true")
public class BackupJob {

    private static final Logger log = LoggerFactory.getLogger(BackupJob.class);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    /** Host, port and database parsed from a {@code jdbc:postgresql://host:port/db?...} URL. */
    record Target(String host, int port, String database) {
    }

    private final AuditLogService audit;
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final String pgDump;
    private final Path dir;
    private final int retentionDays;
    private final ZoneId zone;

    BackupJob(AuditLogService audit,
              @Value("${spring.datasource.url}") String jdbcUrl,
              @Value("${spring.datasource.username}") String username,
              @Value("${spring.datasource.password}") String password,
              @Value("${eduasset.backup.pg-dump:pg_dump}") String pgDump,
              @Value("${eduasset.backup.dir:backups}") String dir,
              @Value("${eduasset.backup.retention-days:30}") int retentionDays,
              @Value("${eduasset.zone:Asia/Manila}") String zone) {
        this.audit = audit;
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.pgDump = pgDump;
        this.dir = Path.of(dir);
        this.retentionDays = retentionDays;
        this.zone = ZoneId.of(zone);
    }

    @Scheduled(cron = "${eduasset.backup.cron:0 0 3 * * *}", zone = "${eduasset.zone:Asia/Manila}")
    public void run() {
        Path file = dir.resolve("eduasset-" + STAMP.format(LocalDateTime.now(zone)) + ".dump");
        try {
            Files.createDirectories(dir);
            Target target = parse(jdbcUrl);
            List<String> command = List.of(pgDump, "--format=custom", "--no-owner", "--no-privileges",
                    "--host=" + target.host(), "--port=" + target.port(), "--username=" + username,
                    "--dbname=" + target.database(), "--file=" + file.toAbsolutePath());
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            builder.environment().put("PGPASSWORD", password == null ? "" : password);
            builder.environment().put("PGSSLMODE", "require");
            Process process = builder.start();
            String output = new String(process.getInputStream().readAllBytes());
            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("pg_dump did not finish within 30 minutes.");
            }
            if (process.exitValue() != 0) {
                throw new IOException("pg_dump exited with " + process.exitValue() + ": " + firstLine(output));
            }
            int removed = prune(dir, retentionDays, Instant.now());
            String detail = "Backup %s (%d KB); %d dump(s) older than %d days removed."
                    .formatted(file.getFileName(), Files.size(file) / 1024, removed, retentionDays);
            log.info(detail);
            audit.recordSystem("BACKUP_COMPLETED", "DATABASE", "backup", detail);
        } catch (Exception ex) {
            String detail = "Backup failed: " + ex.getMessage();
            log.error(detail);
            audit.recordSystem("BACKUP_FAILED", "DATABASE", "backup", detail);
        }
    }

    static Target parse(String jdbcUrl) {
        if (jdbcUrl == null || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw new IllegalArgumentException("DB_URL is not a jdbc:postgresql:// URL.");
        }
        URI uri = URI.create(jdbcUrl.substring("jdbc:".length()));
        String database = uri.getPath() == null || uri.getPath().length() <= 1 ? "postgres" : uri.getPath().substring(1);
        return new Target(uri.getHost(), uri.getPort() > 0 ? uri.getPort() : 5432, database);
    }

    /** Deletes {@code eduasset-*.dump} files older than {@code days}; returns how many. */
    static int prune(Path dir, int days, Instant now) throws IOException {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        Instant cutoff = now.minus(Duration.ofDays(days));
        List<Path> old = new ArrayList<>();
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : (Iterable<Path>) files::iterator) {
                String name = p.getFileName().toString();
                if (name.startsWith("eduasset-") && name.endsWith(".dump")
                        && Files.getLastModifiedTime(p).toInstant().isBefore(cutoff)) {
                    old.add(p);
                }
            }
        }
        for (Path p : old) {
            Files.deleteIfExists(p);
        }
        return old.size();
    }

    private static String firstLine(String text) {
        String line = text == null ? "" : text.strip().split("\\R", 2)[0];
        return line.length() > 300 ? line.substring(0, 300) : line;
    }
}
