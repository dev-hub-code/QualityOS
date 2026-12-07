package com.qualityos.subscription.service;

import com.qualityos.common.attachment.FileStorage;
import com.qualityos.common.audit.AuditService;
import com.qualityos.common.config.CorrelationIdFilter;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ErrorCode;
import com.qualityos.common.exception.QualityOsException;
import com.qualityos.common.exception.ResourceNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Everything an organisation holds, as a ZIP: the organisation and its members, a JSON file for each table it has rows
 * in, and the files it attached. Secrets (password and key hashes, tokens, sealed values) are left out. Also erases a
 * closed organisation once its 90 days are over, files and all.
 */
@Service
public class OrganisationData {

    private static final Logger log = LoggerFactory.getLogger(OrganisationData.class);

    public record Erased(UUID tenant, String summary) {
    }

    private record StoredFile(String kind, UUID id, String storageKey, String fileName) {
    }

    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final AuditService audit;
    private final PlatformStepUp stepUp;
    private final TransactionTemplate tx;

    OrganisationData(JdbcTemplate jdbc, FileStorage storage, AuditService audit, PlatformStepUp stepUp,
            PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.audit = audit;
        this.stepUp = stepUp;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** The organisation's own export, by someone who manages it; recorded in its audit log. */
    public void exportOwn(UUID tenant, OutputStream out) {
        tx.executeWithoutResult(status -> {
            write(tenant, out);
            audit.record("ORGANIZATION_EXPORTED", "Organization", tenant, null, Map.of());
        });
    }

    /** A Super Admin's export, with a reason and the password again; recorded in the Control Center audit log. */
    public void exportForOperator(UUID tenant, String reason, String address, OutputStream out) {
        stepUp.require();
        String outcome = tx.execute(status -> jdbc.queryForObject(
                "SELECT control_center.organisation_export_record(?, ?, ?, ?)", String.class, tenant, reason, address,
                MDC.get(CorrelationIdFilter.MDC_KEY)));
        switch (String.valueOf(outcome)) {
            case "OK" -> { }
            case "NOT_SUPER" -> throw new QualityOsException(ErrorCode.FORBIDDEN,
                    "Only a Super Admin exports an organisation's data.");
            case "REASON" -> throw new BusinessRuleException("Say why, in up to 500 characters.");
            case "UNKNOWN" -> throw new ResourceNotFoundException("Organisation", tenant.toString());
            default -> throw new IllegalStateException("Unexpected outcome " + outcome);
        }
        tx.executeWithoutResult(status -> write(tenant, out));
    }

    private void write(UUID tenant, OutputStream out) {
        try {
            ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
            entry(zip, "organisation.json", jdbc.queryForObject(
                    "SELECT control_center.organisation_export_profile(?)", String.class, tenant));
            List<String> written = new ArrayList<>();
            for (String table : jdbc.queryForList("SELECT control_center.organisation_export_tables()", String.class)) {
                boolean[] any = {false};
                jdbc.query("SELECT control_center.organisation_export_rows(?, ?)", rows -> {
                    try {
                        if (!any[0]) {
                            zip.putNextEntry(new ZipEntry("data/" + table + ".json"));
                            zip.write("[\n".getBytes(StandardCharsets.UTF_8));
                            any[0] = true;
                        } else {
                            zip.write(",\n".getBytes(StandardCharsets.UTF_8));
                        }
                        zip.write(rows.getString(1).getBytes(StandardCharsets.UTF_8));
                    } catch (IOException failure) {
                        throw new UncheckedIOException(failure);
                    }
                }, tenant, table);
                if (any[0]) {
                    zip.write("\n]\n".getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                    written.add(table);
                }
            }
            List<StoredFile> files = files(tenant).stream().filter(file -> file.kind().equals("ATTACHMENT")).toList();
            for (StoredFile file : files) {
                zip.putNextEntry(new ZipEntry("files/" + file.id() + "-" + safe(file.fileName())));
                try (InputStream content = storage.open(file.storageKey())) {
                    content.transferTo(zip);
                } catch (IOException missing) {
                    log.warn("Attachment {} could not be read for an export", file.id());
                }
                zip.closeEntry();
            }
            entry(zip, "README.txt", """
                    Everything this organisation holds in QualityOS, as it stood when exported.

                    organisation.json  the organisation and its members
                    data/              one JSON file for each kind of record, each an array of rows (%d files)
                    files/             the files attached to records (%d files), named by the attachment's id

                    Password and key hashes, tokens and other secrets are left out.
                    """.formatted(written.size(), files.size()));
            zip.finish();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    /** Closed organisations whose 90 days are over, erased one at a time; one that fails is tried again next run. */
    public List<Erased> eraseDue() {
        List<UUID> due = tx.execute(status -> jdbc.queryForList("SELECT control_center.organisation_erase_due()",
                UUID.class));
        List<Erased> erased = new ArrayList<>();
        for (UUID tenant : due) {
            try {
                List<StoredFile> files = new ArrayList<>();
                String summary = tx.execute(status -> {
                    files.addAll(files(tenant));
                    return jdbc.queryForObject("SELECT control_center.organisation_erase(?)", String.class, tenant);
                });
                if (summary == null) {
                    continue;
                }
                for (StoredFile file : files) {
                    try {
                        storage.delete(file.storageKey());
                    } catch (IOException | RuntimeException failure) {
                        log.warn("File {} of erased organisation {} could not be deleted: {}", file.id(), tenant,
                                failure.getMessage());
                    }
                }
                erased.add(new Erased(tenant, summary));
            } catch (RuntimeException failure) {
                log.error("Organisation {} could not be erased", tenant, failure);
            }
        }
        return erased;
    }

    private List<StoredFile> files(UUID tenant) {
        return jdbc.query("SELECT * FROM control_center.organisation_files(?)", (rows, row) -> new StoredFile(
                rows.getString("kind"), rows.getObject("id", UUID.class), rows.getString("storage_key"),
                rows.getString("file_name")), tenant);
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String safe(String name) {
        String cleaned = name == null ? "file" : name.replaceAll("[^A-Za-z0-9._ -]", "_").trim();
        return cleaned.isEmpty() ? "file" : cleaned.substring(0, Math.min(cleaned.length(), 120));
    }
}
