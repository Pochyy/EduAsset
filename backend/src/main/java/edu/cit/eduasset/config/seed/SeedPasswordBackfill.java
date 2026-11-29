package edu.cit.eduasset.config.seed;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.cit.eduasset.config.EduAssetProperties;
import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dev-only seed step: gives the seed accounts a password when they have none.
 *
 * <p>{@link DevSeedLoader} writes a null {@code password_hash} when {@code SEED_USER_PASSWORD} is
 * unset at the moment it runs, warns, and then skips on every later boot because users now exist.
 * A dev database first seeded without that variable is therefore left with accounts nobody can log
 * in to, and setting the variable afterwards changes nothing. This step closes that gap.
 *
 * <h2>Scope and safety</h2>
 * <ul>
 *   <li>Dev profile only. It never runs against a production profile.</li>
 *   <li>Only the accounts named in {@code docs/SEED-DATA.json} — a real account created through
 *       the application is never matched.</li>
 *   <li>Only where {@code password_hash IS NULL}. An account that already has a password keeps it,
 *       so this cannot reset or overwrite anyone's credentials.</li>
 *   <li>{@code TECHNICIAN} is skipped: §2 gives that role no portal, and {@link DevSeedLoader}
 *       deliberately leaves it without a password.</li>
 * </ul>
 *
 * <p>Runs before {@link RequisitionBaselineBackfill} so a boot that fixes a dev database leaves it
 * both loginable and able to serve requisitions.
 */
@Component
@Profile("dev")
@Order(12)
public class SeedPasswordBackfill implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedPasswordBackfill.class);

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PasswordEncoder passwordEncoder;
    private final EduAssetProperties props;

    public SeedPasswordBackfill(JdbcTemplate jdbc, ObjectMapper mapper,
                                PasswordEncoder passwordEncoder, EduAssetProperties props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.passwordEncoder = passwordEncoder;
        this.props = props;
    }

    @Override
    @Transactional
    @SuppressWarnings("unchecked")
    public void run(String... args) throws Exception {
        String passwordRaw = props.seed().userPassword();
        if (passwordRaw == null || passwordRaw.isBlank()) {
            log.debug("SEED_USER_PASSWORD is not set; skipping the seed password backfill.");
            return;
        }

        Path seedPath = Paths.get(props.seed().path()).toAbsolutePath().normalize();
        File seedFile = seedPath.toFile();
        if (!seedFile.exists()) {
            log.warn("Seed file not found: {}; skipping the seed password backfill.", seedPath);
            return;
        }
        Map<String, Object> seed = mapper.readValue(seedFile, new TypeReference<>() { });
        List<Map<String, Object>> users = (List<Map<String, Object>>) seed.get("users");
        if (users == null) {
            return;
        }

        int updated = 0;
        for (Map<String, Object> u : users) {
            if ("TECHNICIAN".equals(u.get("role"))) {
                continue;
            }
            // Hashed per account rather than once: BCrypt salts each hash, and sharing one salted
            // hash across accounts would leak that they hold the same password.
            updated += jdbc.update(
                    "UPDATE users SET password_hash = ? WHERE id = ? AND password_hash IS NULL",
                    passwordEncoder.encode(passwordRaw), u.get("id"));
        }

        if (updated > 0) {
            log.info("Seed password backfill: set a password on {} seed account(s) that had none.",
                    updated);
        } else {
            log.debug("Seed password backfill: every seed account already has a password.");
        }
    }
}
