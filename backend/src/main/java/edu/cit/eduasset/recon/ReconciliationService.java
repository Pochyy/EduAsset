package edu.cit.eduasset.recon;

import edu.cit.eduasset.common.AuditFlagService;
import edu.cit.eduasset.common.AuditLogService;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.PageResponse;
import edu.cit.eduasset.common.enums.AuditFlagType;
import edu.cit.eduasset.common.enums.FlagSeverity;
import edu.cit.eduasset.common.enums.ReconciliationFrequency;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.common.time.AppClock;
import edu.cit.eduasset.units.UnitQueryService;
import edu.cit.eduasset.units.UnitSnapshot;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Periodic reconciliation: API-CONTRACT §7 {@code /reconciliation-sessions}, FR-3.26.
 *
 * <p>This is the only control in the system that can catch a unit which left without any
 * transaction recording it. Every other check reasons from the ledger; this one walks the room and
 * compares what is physically there against what the ledger claims. It therefore has to tolerate
 * things the rest of the backend rejects — an asset ID belonging to no unit is recorded, not
 * refused, because "a label nobody can account for" is a finding.
 *
 * <p><b>It never writes to a unit.</b> A missing unit stays {@code IN_USE} in its room. The system
 * does not decide on its own that an asset is gone: it raises a flag, and the custodian decides in
 * the Audit Queue. The same reasoning as condemnation in §7 — the system recommends, a person
 * decides.
 *
 * <p>Whole flow is {@code CENTRAL_CUSTODIAN} (§2) and every step writes an audit entry in the same
 * transaction as the change, so a rollback takes the log entry with it.
 */
@Service
public class ReconciliationService {

    private final ReconciliationSessionRepository sessions;
    private final ReconciliationScanRepository scans;
    private final UnitQueryService units;
    private final AuditFlagService flags;
    private final AuditLogService audit;
    private final AppClock clock;
    private final JdbcTemplate jdbc;

    ReconciliationService(ReconciliationSessionRepository sessions,
                          ReconciliationScanRepository scans,
                          UnitQueryService units,
                          AuditFlagService flags,
                          AuditLogService audit,
                          AppClock clock,
                          JdbcTemplate jdbc) {
        this.sessions = sessions;
        this.scans = scans;
        this.units = units;
        this.flags = flags;
        this.audit = audit;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    // -------------------------------------------------------------------------
    // GET /reconciliation-sessions
    // -------------------------------------------------------------------------

    /**
     * A page of sessions, newest first — the order the screen lists past walks and upcoming
     * schedules in.
     *
     * <p>Sorted by {@code createdAt} then {@code sessionId}, because {@code createdAt} alone is not
     * a total order: two sessions scheduled in the same request batch share a timestamp, and a page
     * boundary falling between them could otherwise show one row twice or skip it.
     */
    @Transactional(readOnly = true)
    public PageResponse<ReconciliationSessionDto> list(Integer page, Integer size) {
        var pageable = PageResponse.pageable(page, size,
                Sort.by(Sort.Direction.DESC, "createdAt", "sessionId"));
        var found = sessions.findAllByOrderByCreatedAtDescSessionIdDesc(pageable);
        // One query per room and one for every scan count, not three per session: against a
        // remote database each query is a round trip, and the list grows with every session.
        java.util.Map<String, String> names = new java.util.HashMap<>();
        java.util.Map<String, Integer> expectedCounts = new java.util.HashMap<>();
        java.util.Map<String, Integer> scanCounts = scanCounts(
                found.getContent().stream().map(ReconciliationSessionEntity::getSessionId).toList());
        return PageResponse.of(found, session -> ReconciliationSessionDto.of(session,
                names.computeIfAbsent(session.getRoomId(), this::roomName),
                expectedCounts.computeIfAbsent(session.getRoomId(), room -> expectedIds(room).size()),
                scanCounts.getOrDefault(session.getSessionId(), 0)));
    }

    /** Scans recorded per session, for the given sessions, in one query. */
    private java.util.Map<String, Integer> scanCounts(List<String> sessionIds) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        if (sessionIds.isEmpty()) return out;
        String marks = String.join(",", java.util.Collections.nCopies(sessionIds.size(), "?"));
        jdbc.query("SELECT session_id, count(*) AS n FROM reconciliation_scans WHERE session_id IN ("
                        + marks + ") GROUP BY session_id",
                rs -> { out.put(rs.getString("session_id"), rs.getInt("n")); },
                sessionIds.toArray());
        return out;
    }

    // -------------------------------------------------------------------------
    // POST /reconciliation-sessions
    // -------------------------------------------------------------------------

    /**
     * Schedules a walk of one room and returns it with its {@code nextScanAt} (FR-3.26).
     *
     * <p>The room is validated against {@code labs} rather than against "does this room have any
     * units", so scheduling a scan of a room that has been emptied is allowed — that is precisely
     * the room worth walking.
     */
    @Transactional
    public ReconciliationSessionDto create(NewSessionRequest body, CurrentUser actor) {
        String roomName = roomNameOrThrow(body.roomId());
        OffsetDateTime now = clock.now();

        var session = new ReconciliationSessionEntity(
                nextSessionId(), body.roomId(), body.frequency(),
                nextScanAt(body.frequency(), now), actor.userId(), now);
        sessions.save(session);

        audit.record(actor, "RECONCILIATION_SCHEDULED", "RECONCILIATION_SESSION",
                session.getSessionId(),
                "Scheduled a %s reconciliation of %s (%s).".formatted(
                        body.frequency(), roomName, body.roomId()));

        return toDto(session);
    }

    /**
     * {@code ONCE} has no next scan: it is a one-off walk, and a date the screen would render as
     * "repeats never" is worse than no date. {@code WEEKLY} and {@code MONTHLY} are calendar
     * arithmetic on the campus clock, so a monthly scan lands on the same day of the month rather
     * than drifting by 30 days a time.
     */
    private static OffsetDateTime nextScanAt(ReconciliationFrequency frequency, OffsetDateTime now) {
        return switch (frequency) {
            case ONCE -> null;
            case WEEKLY -> now.plusWeeks(1);
            case MONTHLY -> now.plusMonths(1);
        };
    }

    // -------------------------------------------------------------------------
    // POST /reconciliation-sessions/{id}/scans
    // -------------------------------------------------------------------------

    /**
     * Records one scan. Idempotent per session: the same asset twice is
     * {@code 409 DUPLICATE_SCAN}, which is what makes the progress count trustworthy — a staff
     * member who loses their place and re-scans a shelf cannot inflate "7 of 8 found".
     *
     * <p>An unknown asset ID is accepted with a 200. It is a finding, not a bad request, and the
     * person holding the scanner needs the walk to continue.
     *
     * <p>Scanning a unit that is {@code RETIRED} or {@code CONDEMNED_BER} also raises a
     * {@code RETIRED_RESCAN} flag (FR-3.25): a retired unit can never be issued again, so its QR
     * code turning up on a shelf means either the retirement or the shelf is wrong. The scan still
     * succeeds — the flag is the output, and refusing the scan would hide it.
     */
    @Transactional
    public ScanRecorded scan(String sessionId, ReconScanRequest body, CurrentUser actor) {
        var session = sessionOrThrow(sessionId);
        if (session.isFinished()) {
            throw ApiException.conflict(ErrorCode.SESSION_FINISHED,
                    "Session %s is finished and accepts no more scans.".formatted(sessionId));
        }

        String assetId = body.assetId().trim().toUpperCase(java.util.Locale.ROOT);
        if (scans.existsBySessionIdAndAssetId(sessionId, assetId)) {
            throw ApiException.conflict(ErrorCode.DUPLICATE_SCAN,
                    "%s was already scanned in this session.".formatted(assetId));
        }

        scans.save(new ReconciliationScanEntity(sessionId, assetId, actor.userId(), clock.now()));
        session.markInProgress();

        Set<String> expected = expectedIds(session.getRoomId());
        boolean known = units.exists(assetId);
        boolean isExpected = expected.contains(assetId);

        audit.record(actor, "RECONCILIATION_SCANNED", "RECONCILIATION_SESSION", sessionId,
                "Scanned %s in %s: %s.".formatted(assetId, session.getRoomId(),
                        isExpected ? "expected" : known ? "not registered to this room" : "unknown ID"));

        if (known) {
            flagIfRetired(assetId, session, actor);
        }

        return new ScanRecorded(sessionId, assetId, known, isExpected,
                scans.findBySessionIdOrderByAtAscIdAsc(sessionId).size(), expected.size());
    }

    private void flagIfRetired(String assetId, ReconciliationSessionEntity session,
                               CurrentUser actor) {
        UnitSnapshot unit = units.snapshot(assetId);
        if (!unit.isTerminal()) {
            return;
        }
        flags.create(AuditFlagType.RETIRED_RESCAN, FlagSeverity.HIGH,
                "Retired unit scanned again",
                assetId,
                "%s · %s".formatted(session.getRoomId(), unit.inventoryStatus()),
                ("%s is %s / %s, but its QR code was scanned during the reconciliation of %s. "
                        + "A retired unit can never be issued again — confirm whether the "
                        + "retirement or the unit's presence in the room is wrong.")
                        .formatted(assetId, unit.inventoryStatus(), unit.healthState(),
                                session.getRoomId()));
        audit.record(actor, "RETIRED_RESCAN_FLAGGED", "UNIT", assetId,
                "Retired unit scanned during reconciliation %s.".formatted(session.getSessionId()));
    }

    // -------------------------------------------------------------------------
    // POST /reconciliation-sessions/{id}/finish
    // -------------------------------------------------------------------------

    /**
     * Compares the session's scans with the room's expected units, stores the summary and raises
     * one {@code RECONCILIATION} flag per discrepancy (§7).
     *
     * <p>Each flag's {@code entityId} is the <b>asset ID</b>, not the room. Two reasons. One, §7
     * says a flag per discrepancy, and the discrepancy is a unit. Two,
     * {@link AuditFlagService#create} is idempotent on (type, entityId) among open flags, so
     * keying on the asset makes a second walk of the same room add nothing for a unit that is
     * still missing — the custodian gets one flag per unaccounted unit, not one per walk. Keying
     * on the room would instead collapse every discrepancy in a room into a single flag and
     * collide with the seed's own room-level flag.
     *
     * <p>Finishing is terminal and single-shot: a second finish is {@code 409 SESSION_FINISHED}.
     * The scan set is the evidence of one walk at one time, and re-finishing it later against a
     * room that has since changed would overwrite the finding with a different question's answer.
     */
    @Transactional
    public FinishResult finish(String sessionId, CurrentUser actor) {
        var session = sessionOrThrow(sessionId);
        if (session.isFinished()) {
            throw ApiException.conflict(ErrorCode.SESSION_FINISHED,
                    "Session %s has already been finished.".formatted(sessionId));
        }

        Set<String> expected = expectedIds(session.getRoomId());
        Set<String> scanned = new LinkedHashSet<>();
        scans.findBySessionIdOrderByAtAscIdAsc(sessionId)
                .forEach(scan -> scanned.add(scan.getAssetId()));

        List<String> matched = new ArrayList<>(new TreeSet<>(intersection(expected, scanned)));
        List<String> missing = new ArrayList<>(new TreeSet<>(difference(expected, scanned)));
        List<String> unexpected = new ArrayList<>(new TreeSet<>(difference(scanned, expected)));

        session.finish(actor.userId(), clock.now(), matched.size(), missing.size(),
                unexpected.size());

        int created = 0;
        for (String assetId : missing) {
            created += raiseFlag(session, assetId, true) ? 1 : 0;
        }
        for (String assetId : unexpected) {
            created += raiseFlag(session, assetId, false) ? 1 : 0;
        }

        audit.record(actor, "RECONCILIATION_FINISHED", "RECONCILIATION_SESSION", sessionId,
                ("%s scan finished: %d of %d expected units found, %d missing, %d unexpected; "
                        + "%d new audit flag(s).").formatted(
                        session.getRoomId(), matched.size(), expected.size(), missing.size(),
                        unexpected.size(), created));

        return new FinishResult(sessionId, session.getRoomId(), expected.size(),
                matched, missing, unexpected, created);
    }

    /** @return true when this call actually created a flag, rather than finding one already open */
    private boolean raiseFlag(ReconciliationSessionEntity session, String assetId, boolean isMissing) {
        boolean alreadyOpen = flags.hasOpenFlag(AuditFlagType.RECONCILIATION, assetId);
        String room = session.getRoomId();
        String title = isMissing
                ? "Reconciliation: %s missing from %s".formatted(assetId, room)
                : "Reconciliation: %s unexpected in %s".formatted(assetId, room);
        String detail = isMissing
                ? ("%s was expected in %s but was not scanned during session %s. Confirm its "
                   + "location before the ledger is relied on again.")
                        .formatted(assetId, room, session.getSessionId())
                : ("%s was scanned in %s during session %s but is not registered to that room. "
                   + "Confirm where it belongs and whether it was moved without a record.")
                        .formatted(assetId, room, session.getSessionId());

        flags.create(AuditFlagType.RECONCILIATION, FlagSeverity.MEDIUM, title, assetId,
                "%s · %s".formatted(session.getSessionId(), room), detail);
        return !alreadyOpen;
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Set<String> intersection(Set<String> left, Set<String> right) {
        Set<String> out = new LinkedHashSet<>(left);
        out.retainAll(right);
        return out;
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> out = new LinkedHashSet<>(left);
        out.removeAll(right);
        return out;
    }

    private Set<String> expectedIds(String roomId) {
        Set<String> out = new LinkedHashSet<>();
        units.expectedInRoom(roomId).forEach(unit -> out.add(unit.assetId()));
        return out;
    }

    private ReconciliationSessionEntity sessionOrThrow(String sessionId) {
        return sessions.findById(sessionId)
                .orElseThrow(() -> ApiException.notFound("Reconciliation session", sessionId));
    }

    /** The room must be a real lab; an unknown {@code roomId} is a 404, not an empty walk. */
    private String roomNameOrThrow(String roomId) {
        try {
            return jdbc.queryForObject("SELECT name FROM labs WHERE lab_id = ?", String.class,
                    roomId);
        } catch (EmptyResultDataAccessException ex) {
            throw ApiException.notFound("Room", roomId);
        }
    }

    private String roomName(String roomId) {
        List<String> names = jdbc.queryForList("SELECT name FROM labs WHERE lab_id = ?",
                String.class, roomId);
        return names.isEmpty() ? roomId : names.get(0);
    }

    /** Allocates {@code RS-###}, continuing whatever is already in the table. */
    private String nextSessionId() {
        Integer highest = sessions.highestSequence();
        return "RS-%03d".formatted((highest == null ? 0 : highest) + 1);
    }

    private ReconciliationSessionDto toDto(ReconciliationSessionEntity session) {
        return ReconciliationSessionDto.of(session, roomName(session.getRoomId()),
                expectedIds(session.getRoomId()).size(),
                scans.findBySessionIdOrderByAtAscIdAsc(session.getSessionId()).size());
    }
}
