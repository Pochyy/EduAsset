package edu.cit.eduasset.units;

import edu.cit.eduasset.common.error.ApiError;
import edu.cit.eduasset.common.error.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The label data behind the QR PDFs (FR-3.03, FR-3.04): {@code GET /units/{assetId}/qr} and
 * {@code POST /qr-sheets}. Labels are printed in the order asked for; an unknown asset ID is a 404
 * naming every missing ID, so a sheet is never printed with a gap nobody notices.
 */
@Service
public class QrLabelService {

    /** One sheet run; 500 matches the largest intake (FR-4.08 quantity 1-500). */
    public static final int MAX_LABELS = 500;

    private final NamedParameterJdbcTemplate jdbc;
    private final QrLabelPdfLayout layout;

    QrLabelService(NamedParameterJdbcTemplate jdbc, QrLabelPdfLayout layout) {
        this.jdbc = jdbc;
        this.layout = layout;
    }

    /** The PDF for these units, in the given order. */
    @Transactional(readOnly = true)
    public byte[] sheet(List<String> assetIds) {
        return layout.render("QR labels", labels(assetIds));
    }

    @Transactional(readOnly = true)
    public List<QrLabelPdfLayout.Label> labels(List<String> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            throw ApiException.validation("Request validation failed.",
                    List.of(new ApiError.FieldError("assetIds", "Give at least one asset ID.")));
        }
        Set<String> wanted = new LinkedHashSet<>();
        for (String id : assetIds) {
            if (id != null && !id.isBlank()) {
                wanted.add(id.trim().toUpperCase(Locale.ROOT));
            }
        }
        if (wanted.isEmpty() || wanted.size() > MAX_LABELS) {
            throw ApiException.validation("Request validation failed.", List.of(new ApiError.FieldError(
                    "assetIds", "Give 1 to " + MAX_LABELS + " asset IDs.")));
        }

        Map<String, QrLabelPdfLayout.Label> found = new LinkedHashMap<>();
        jdbc.query("""
                SELECT u.asset_id, u.qr_payload, i.name
                  FROM units u
                  JOIN items i ON i.item_id = u.item_id
                 WHERE u.asset_id IN (:ids)
                """, new MapSqlParameterSource("ids", wanted), rs -> {
            found.put(rs.getString("asset_id"), new QrLabelPdfLayout.Label(
                    rs.getString("asset_id"), rs.getString("qr_payload"), rs.getString("name")));
        });

        List<String> missing = new ArrayList<>();
        List<QrLabelPdfLayout.Label> ordered = new ArrayList<>(wanted.size());
        for (String id : wanted) {
            QrLabelPdfLayout.Label label = found.get(id);
            if (label == null) {
                missing.add(id);
            } else {
                ordered.add(label);
            }
        }
        if (!missing.isEmpty()) {
            throw ApiException.notFound("Unit", String.join(", ", missing));
        }
        return ordered;
    }
}
