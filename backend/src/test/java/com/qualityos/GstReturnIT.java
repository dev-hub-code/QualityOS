package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/** Slice 6b: invoices numbered once for the platform, the place of supply of a buyer without a GSTIN, and GSTR-1. */
@TestPropertySource(properties = {"qualityos.billing.seller-gstin=27AAPFU0939F1ZV", "qualityos.billing.sac-code=998314"})
class GstReturnIT extends AbstractIntegrationTest {

    private static final String PLATFORM = "/api/v1/platform";
    private static final String REASON = "Requested by the customer";
    private static final String BUYER_GSTIN = "27AAKCD4321M1ZG";

    private Session admin;

    @BeforeEach
    void setUp() throws Exception {
        admin = register();
        makeOperator(admin, "SUPER_ADMIN");
    }

    private String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions profile(Session owner, String gstin, String stateCode) throws Exception {
        String current = body(as(owner, get("/api/v1/organizations/" + owner.tenantId())));
        Map<String, Object> change = new HashMap<>();
        change.put("name", JsonPath.read(current, "$.data.name"));
        change.put("countryCode", "IN");
        change.put("timezone", "Asia/Kolkata");
        change.put("currency", "INR");
        change.put("locale", "en-IN");
        change.put("gstin", gstin);
        change.put("stateCode", stateCode);
        change.put("version", ((Number) JsonPath.read(current, "$.data.version")).longValue());
        return as(owner, put("/api/v1/organizations/" + owner.tenantId()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(change)));
    }

    private String invoice(Session owner, String amount) throws Exception {
        String plan = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM subscription_plans WHERE code = 'GROWTH'", String.class);
        return JsonPath.read(body(as(admin, postJson(PLATFORM + "/organisations/" + owner.tenantId() + "/invoices",
                Map.of("planId", plan, "cycle", "MONTHLY", "amount", amount, "reason", REASON)))
                .andExpect(status().isCreated())), "$.data.id");
    }

    private String number(String invoice) {
        return asDatabaseSuperuser().queryForObject(
                "SELECT invoice_number FROM subscription_invoices WHERE id = ?::uuid", String.class, invoice);
    }

    private ResultActions detail(Session owner, String invoice) throws Exception {
        return as(admin, get(PLATFORM + "/organisations/" + owner.tenantId() + "/invoices/" + invoice));
    }

    private static String financialYear() {
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        int starts = today.getMonthValue() >= 4 ? today.getYear() : today.getYear() - 1;
        return "%02d%02d".formatted(starts % 100, (starts + 1) % 100);
    }

    @Test
    void invoicesAreNumberedInOneSeriesForThePlatformEachFinancialYear() throws Exception {
        Session one = register();
        Session two = register();
        String first = number(invoice(one, "1000"));
        String second = number(invoice(two, "1000"));

        assertThat(first).matches("BILL-" + financialYear() + "-[0-9]{6}").hasSizeLessThanOrEqualTo(16);
        assertThat(second).matches("BILL-" + financialYear() + "-[0-9]{6}").isNotEqualTo(first);
        assertThat(Long.parseLong(second.substring(10))).isGreaterThan(Long.parseLong(first.substring(10)));
        // Only the function that hands numbers out reaches the series.
        asAppRole(one.tenantId(), jdbc -> org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> jdbc.queryForList("SELECT * FROM billing_number_series"))
                .isInstanceOf(org.springframework.dao.DataAccessException.class));
    }

    @Test
    void aBuyerWithoutAGstinIsChargedByTheStateItGives() throws Exception {
        Session karnataka = register();
        profile(karnataka, null, "29").andExpect(status().isOk()).andExpect(jsonPath("$.data.stateCode").value("29"));
        detail(karnataka, invoice(karnataka, "1000"))
                .andExpect(jsonPath("$.data.taxTreatment").value("INTER_STATE"))
                .andExpect(jsonPath("$.data.placeOfSupply").value("29"))
                .andExpect(jsonPath("$.data.igstAmount").value(180.0));

        // No state given: the seller's own, as the law has it without an address on record.
        Session unknown = register();
        detail(unknown, invoice(unknown, "1000"))
                .andExpect(jsonPath("$.data.taxTreatment").value("INTRA_STATE"))
                .andExpect(jsonPath("$.data.placeOfSupply").value("27"))
                .andExpect(jsonPath("$.data.cgstAmount").value(90.0))
                .andExpect(jsonPath("$.data.sgstAmount").value(90.0));

        // The GSTIN's state wins, and the two must agree when both are given.
        Session registered = register();
        profile(registered, BUYER_GSTIN, "29").andExpect(status().isUnprocessableContent());
        profile(registered, null, "99").andExpect(status().isUnprocessableContent());
        profile(registered, BUYER_GSTIN, "27").andExpect(status().isOk());
        detail(registered, invoice(registered, "1000")).andExpect(jsonPath("$.data.taxTreatment").value("INTRA_STATE"));
    }

    @Test
    void theReturnPutsEachDocumentInTheTableGstr1TakesItIn() throws Exception {
        Session business = register();
        profile(business, BUYER_GSTIN, null).andExpect(status().isOk());
        String b2b = invoice(business, "1000");
        as(admin, postJson(PLATFORM + "/organisations/" + business.tenantId() + "/invoices/" + b2b + "/payments",
                Map.of("reference", "UTR-" + UUID.randomUUID(), "amount", "1180.00", "failed", false, "method", "UPI",
                        "paidOn", LocalDate.now().toString(), "notes", "Checked against the statement")))
                .andExpect(status().isCreated());
        String note = JsonPath.read(body(as(admin, postJson(PLATFORM + "/organisations/" + business.tenantId()
                + "/invoices/" + b2b + "/credit-notes", Map.of("amount", "100", "reason", "Charged twice",
                "refundBy", "BANK", "reference", "UTR-" + UUID.randomUUID(),
                "refundedOn", LocalDate.now().minusDays(1).toString(), "endAccess", false)))
                .andExpect(status().isCreated())), "$.data.creditNoteNumber");
        assertThat(note).matches("CN-" + financialYear() + "-[0-9]{6}");

        Session large = register();
        profile(large, null, "29").andExpect(status().isOk());
        String b2cl = invoice(large, "100000");
        Session small = register();
        profile(small, null, "29").andExpect(status().isOk());
        String b2cs = invoice(small, "1000");

        YearMonth month = YearMonth.from(asDatabaseSuperuser().queryForObject(
                "SELECT issued_on FROM subscription_invoices WHERE id = ?::uuid", LocalDate.class, b2b));
        as(business, get(PLATFORM + "/invoices/gst-return?month=" + month)).andExpect(status().isForbidden());
        byte[] zip = as(admin, get(PLATFORM + "/invoices/gst-return?month=" + month))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        Map<String, String> files = unzip(zip);

        assertThat(files).containsKeys("b2b.csv", "b2cl.csv", "b2cs.csv", "cdnr.csv", "cdnur.csv", "hsn(b2b).csv",
                "hsn(b2c).csv", "docs.csv", "register.csv", "review.csv", "README.txt");
        assertThat(files.get("b2b.csv")).startsWith("GSTIN/UIN of Recipient,Receiver Name,Invoice Number,")
                .contains(BUYER_GSTIN + ",").contains("," + number(b2b) + ",")
                .contains(",1180.00,27-Maharashtra,N,,Regular B2B,,18,1000.00,0.00");
        assertThat(files.get("b2cl.csv")).contains(number(b2cl) + ",").contains(",118000.00,29-Karnataka,,18,100000.00,")
                .doesNotContain(number(b2cs));
        assertThat(files.get("b2cs.csv")).contains("OE,29-Karnataka,,18,");
        assertThat(files.get("b2b.csv") + files.get("b2cl.csv")).doesNotContain(number(b2cs));
        assertThat(files.get("cdnr.csv")).contains(BUYER_GSTIN + ",").contains("," + note + ",")
                .contains(",C,27-Maharashtra,N,Regular B2B,118.00,,18,100.00,0.00");
        assertThat(files.get("hsn(b2b).csv")).contains("998314,Software subscription,NA,0,");
        assertThat(files.get("docs.csv")).contains("Invoices for outward supply,BILL-" + financialYear() + "-")
                .contains("Credit Note,CN-" + financialYear() + "-");
        assertThat(files.get("register.csv")).contains(number(b2b)).contains(number(b2cl)).contains(number(b2cs))
                .contains(note + ",");
        assertThat(files.get("README.txt")).contains("Seller GSTIN: 27AAPFU0939F1ZV");
        assertThat(asDatabaseSuperuser().queryForObject(
                "SELECT count(*)::int FROM audit_logs WHERE tenant_id = ? AND action = 'GST_RETURN_EXPORTED'",
                Integer.class, admin.tenantId())).isEqualTo(1);

        as(admin, get(PLATFORM + "/invoices/gst-return?month=2026-13")).andExpect(status().is4xxClientError());
    }

    private static Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> files = new HashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return files;
    }
}
