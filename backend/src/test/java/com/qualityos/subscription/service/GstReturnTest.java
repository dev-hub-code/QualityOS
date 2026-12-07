package com.qualityos.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class GstReturnTest {

    private static GstReturn.Invoice invoice(String number, String status, String gstin, String pos, String treatment,
            String total, String sac, boolean repeated) {
        BigDecimal amount = new BigDecimal(total);
        return new GstReturn.Invoice(number, LocalDate.of(2026, 11, 5), status, "Acme", "Acme Pvt Ltd", gstin, pos,
                treatment, new BigDecimal("18.00"), amount, null, null, null, BigDecimal.ZERO, amount, sac, repeated);
    }

    @Test
    void eachInvoiceGoesWhereTheReturnTakesIt() {
        assertThat(invoice("A", "PAID", "27AAKCD4321M1ZG", "27", "INTRA_STATE", "1180", "998314", false).section())
                .isEqualTo(GstReturn.Section.B2B);
        assertThat(invoice("B", "PAID", null, "29", "INTER_STATE", "100000.01", "998314", false).section())
                .isEqualTo(GstReturn.Section.B2CL);
        // Not above the limit, or within the state: B2C Small.
        assertThat(invoice("C", "PAID", null, "29", "INTER_STATE", "100000.00", "998314", false).section())
                .isEqualTo(GstReturn.Section.B2CS);
        assertThat(invoice("D", "PAID", null, "27", "INTRA_STATE", "500000", "998314", false).section())
                .isEqualTo(GstReturn.Section.B2CS);
        assertThat(invoice("E", "PAID", null, null, "UNDETERMINED", "1180", "998314", false).section())
                .isEqualTo(GstReturn.Section.REVIEW);
    }

    @Test
    void whatTheReturnWouldRefuseIsListedForReview() {
        GstReturn.Month month = new GstReturn.Month(List.of(
                invoice("BILL-2026-00001", "PAID", null, "27", "UNDETERMINED", "1180", null, true),
                invoice("BILL-2627-000002", "VOID", null, "27", "INTRA_STATE", "1180", "998314", false),
                invoice("BILL-2627-000003", "PAID", null, "27", "INTRA_STATE", "1180", "998314", false)), List.of());

        assertThat(GstReturn.problems(month)).extracting(problem -> problem.get(0) + ": " + problem.get(2))
                .containsExactly(
                        "BILL-2026-00001: GST was not split into CGST and SGST or IGST, because the seller's GSTIN was"
                                + " not set when it was issued: left out of the return",
                        "BILL-2026-00001: No SAC code: set BILLING_SAC_CODE so that invoices carry one",
                        "BILL-2026-00001: Another invoice has the same number, which the return refuses",
                        "BILL-2627-000002: Cancelled: counted in docs.csv, left out of the tables");
    }

    @Test
    void documentsAreSummedBySeriesWithTheCancelledCounted() {
        GstReturn.Month month = new GstReturn.Month(List.of(
                invoice("BILL-2627-000007", "PAID", null, "27", "INTRA_STATE", "1", "998314", false),
                invoice("BILL-2627-000005", "VOID", null, "27", "INTRA_STATE", "1", "998314", false),
                invoice("BILL-2627-000006", "PAID", null, "27", "INTRA_STATE", "1", "998314", false)), List.of());

        assertThat(GstReturn.docs(month)).isEqualTo("""
                Nature of Document,Sr. No. From,Sr. No. To,Total Number,Cancelled
                Invoices for outward supply,BILL-2627-000005,BILL-2627-000007,3,1
                """);
    }

    @Test
    void aCellIsQuotedWhenItMustBeAndAFormulaIsNeutralised() {
        assertThat(GstReturn.cell("Acme, Pune")).isEqualTo("\"Acme, Pune\"");
        assertThat(GstReturn.cell("=HYPERLINK(1)")).isEqualTo("'=HYPERLINK(1)");
        assertThat(GstReturn.cell("-100.00")).isEqualTo("-100.00");
        assertThat(GstReturn.cell(null)).isEmpty();
    }
}
