package edu.cit.eduasset.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The backup job's connection parsing and 30-day retention (NFR-R4). */
class BackupJobTest {

    @Test
    @DisplayName("reads host, port and database from the application's JDBC URL")
    void parse() {
        BackupJob.Target target = BackupJob.parse(
                "jdbc:postgresql://aws-0-ap-northeast-1.pooler.supabase.com:5432/postgres?sslmode=require");
        assertThat(target.host()).isEqualTo("aws-0-ap-northeast-1.pooler.supabase.com");
        assertThat(target.port()).isEqualTo(5432);
        assertThat(target.database()).isEqualTo("postgres");
        assertThatThrownBy(() -> BackupJob.parse("jdbc:mysql://x/y")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("keeps dumps for 30 days and removes only older eduasset dumps")
    void prune(@TempDir Path dir) throws Exception {
        Instant now = Instant.parse("2026-12-14T19:00:00Z");
        Path fresh = Files.createFile(dir.resolve("eduasset-20261210-0300.dump"));
        Path stale = Files.createFile(dir.resolve("eduasset-20261101-0300.dump"));
        Path other = Files.createFile(dir.resolve("notes.txt"));
        Files.setLastModifiedTime(fresh, FileTime.from(now.minus(Duration.ofDays(4))));
        Files.setLastModifiedTime(stale, FileTime.from(now.minus(Duration.ofDays(43))));
        Files.setLastModifiedTime(other, FileTime.from(now.minus(Duration.ofDays(90))));

        assertThat(BackupJob.prune(dir, 30, now)).isEqualTo(1);
        assertThat(fresh).exists();
        assertThat(stale).doesNotExist();
        assertThat(other).exists();
    }
}
