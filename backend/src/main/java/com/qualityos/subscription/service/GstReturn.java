package com.qualityos.subscription.service;

import com.qualityos.common.audit.AuditService;
import com.qualityos.organization.service.IndiaPlaces;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A month's invoices and credit notes as the GSTR-1 offline tool takes them, one CSV a table, with a register of every
 * document and a list of what needs a look before filing. Finance checks it against the tool's current layout and an
 * accountant's advice: it does not cover exemptions, SEZ supplies, exports or amendments.
 */
@Service
public class GstReturn {

    /** An inter-state invoice to a buyer without a GSTIN above this goes in B2C Large, from 1 August 2024. */
    public static final BigDecimal B2CL_ABOVE = new BigDecimal("100000");

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    private static final String INVOICES = "SELECT * FROM platform_gst_invoices(?, ?)";
    private static final String CREDIT_NOTES = "SELECT * FROM platform_gst_credit_notes(?, ?)";
    private static final String NO_SAC = "No SAC code: set BILLING_SAC_CODE so that invoices carry one";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AuditService audit;
    private final String sellerGstin;
    private final IndiaPlaces places;

    public GstReturn(JdbcTemplate jdbc, TransactionTemplate tx, AuditService audit, IndiaPlaces places,
            @Value("${qualityos.billing.seller-gstin:}") String sellerGstin) {
        this.places = places;
        this.jdbc = jdbc;
        this.tx = tx;
        this.audit = audit;
        this.sellerGstin = sellerGstin;
    }

    /** Where a document belongs in the return. */
    enum Section { B2B, B2CL, B2CS, REVIEW }

    record Invoice(String number, LocalDate issuedOn, String status, String organisation, String buyerName,
            String buyerGstin, String placeOfSupply, String treatment, BigDecimal rate, BigDecimal taxable,
            BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal tax, BigDecimal total, String sac,
            boolean repeated) {

        boolean cancelled() {
            return "VOID".equals(status);
        }

        Section section() {
            if ("UNDETERMINED".equals(treatment) || placeOfSupply == null) {
                return Section.REVIEW;
            }
            if (buyerGstin != null) {
                return Section.B2B;
            }
            return "INTER_STATE".equals(treatment) && total.compareTo(B2CL_ABOVE) > 0 ? Section.B2CL : Section.B2CS;
        }
    }

    record CreditNote(String number, LocalDate issuedOn, String organisation, Invoice invoice, BigDecimal taxable,
            BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal tax, BigDecimal total, boolean repeated) {
    }

    public record Month(List<Invoice> invoices, List<CreditNote> creditNotes) {
    }

    /** Reads the month, with a trace in the Control Center's log, because the file carries billing out. */
    public Month read(YearMonth month) {
        LocalDate from = month.atDay(1);
        LocalDate to = month.atEndOfMonth();
        return tx.execute(status -> {
            List<Invoice> invoices = jdbc.query(INVOICES, (rows, row) -> new Invoice(rows.getString("invoice_number"),
                    rows.getObject("issued_on", LocalDate.class), rows.getString("status"),
                    rows.getString("organisation"), rows.getString("buyer_name"), rows.getString("buyer_gstin"),
                    rows.getString("place_of_supply"), rows.getString("tax_treatment"),
                    rows.getBigDecimal("tax_percent"), rows.getBigDecimal("amount"), rows.getBigDecimal("cgst_amount"),
                    rows.getBigDecimal("sgst_amount"), rows.getBigDecimal("igst_amount"),
                    rows.getBigDecimal("tax_amount"), rows.getBigDecimal("total"), rows.getString("sac_code"),
                    rows.getBoolean("repeated")), from, to);
            List<CreditNote> notes = jdbc.query(CREDIT_NOTES, (rows, row) -> new CreditNote(
                    rows.getString("credit_note_number"), rows.getObject("issued_on", LocalDate.class),
                    rows.getString("organisation"),
                    new Invoice(rows.getString("invoice_number"), rows.getObject("invoice_issued_on", LocalDate.class),
                            "ISSUED", rows.getString("organisation"), rows.getString("buyer_name"),
                            rows.getString("buyer_gstin"), rows.getString("place_of_supply"),
                            rows.getString("tax_treatment"), rows.getBigDecimal("tax_percent"), null, null, null, null,
                            null, rows.getBigDecimal("invoice_total"), rows.getString("sac_code"), false),
                    rows.getBigDecimal("amount"), rows.getBigDecimal("cgst_amount"), rows.getBigDecimal("sgst_amount"),
                    rows.getBigDecimal("igst_amount"), rows.getBigDecimal("tax_amount"), rows.getBigDecimal("total"),
                    rows.getBoolean("repeated")), from, to);
            audit.record("GST_RETURN_EXPORTED", "SubscriptionInvoice", null, null,
                    Map.of("month", month.toString(), "invoices", invoices.size(), "creditNotes", notes.size()));
            return new Month(invoices, notes);
        });
    }

    public void write(YearMonth month, Month data, OutputStream out) {
        List<Invoice> issued = data.invoices().stream().filter(invoice -> !invoice.cancelled()).toList();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            entry(zip, "b2b.csv", b2b(issued));
            entry(zip, "b2cl.csv", b2cl(issued));
            entry(zip, "b2cs.csv", b2cs(issued, data.creditNotes()));
            entry(zip, "cdnr.csv", cdnr(data.creditNotes()));
            entry(zip, "cdnur.csv", cdnur(data.creditNotes()));
            entry(zip, "hsn(b2b).csv", hsn(issued, data.creditNotes(), true));
            entry(zip, "hsn(b2c).csv", hsn(issued, data.creditNotes(), false));
            entry(zip, "docs.csv", docs(data));
            entry(zip, "register.csv", register(data));
            entry(zip, "review.csv", review(data));
            entry(zip, "README.txt", readme(month, data));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String b2b(List<Invoice> invoices) {
        return csv("GSTIN/UIN of Recipient,Receiver Name,Invoice Number,Invoice date,Invoice Value,Place Of Supply,"
                + "Reverse Charge,Applicable % of Tax Rate,Invoice Type,E-Commerce GSTIN,Rate,Taxable Value,Cess Amount",
                invoices.stream().filter(invoice -> invoice.section() == Section.B2B).map(invoice -> List.of(
                        invoice.buyerGstin(), invoice.buyerName(), invoice.number(), date(invoice.issuedOn()),
                        money(invoice.total()), pos(invoice.placeOfSupply()), "N", "",
                        "Regular B2B", "", rate(invoice.rate()), money(invoice.taxable()), "0.00")));
    }

    String b2cl(List<Invoice> invoices) {
        return csv("Invoice Number,Invoice date,Invoice Value,Place Of Supply,Applicable % of Tax Rate,Rate,"
                + "Taxable Value,Cess Amount,E-Commerce GSTIN",
                invoices.stream().filter(invoice -> invoice.section() == Section.B2CL).map(invoice -> List.of(
                        invoice.number(), date(invoice.issuedOn()), money(invoice.total()),
                        pos(invoice.placeOfSupply()), "", rate(invoice.rate()),
                        money(invoice.taxable()), "0.00", "")));
    }

    /** One line for each place of supply and rate, net of the month's credit notes on such invoices. */
    String b2cs(List<Invoice> invoices, List<CreditNote> notes) {
        Map<List<String>, BigDecimal> taxable = new LinkedHashMap<>();
        invoices.stream().filter(invoice -> invoice.section() == Section.B2CS).forEach(invoice -> taxable.merge(
                List.of(invoice.placeOfSupply(), rate(invoice.rate())), invoice.taxable(), BigDecimal::add));
        notes.stream().filter(note -> note.invoice().section() == Section.B2CS).forEach(note -> taxable.merge(
                List.of(note.invoice().placeOfSupply(), rate(note.invoice().rate())), note.taxable().negate(),
                BigDecimal::add));
        return csv("Type,Place Of Supply,Applicable % of Tax Rate,Rate,Taxable Value,Cess Amount,E-Commerce GSTIN",
                taxable.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey(Comparator.comparing((List<String> key) -> key.get(0))
                                .thenComparing(key -> new BigDecimal(key.get(1)))))
                        .map(line -> List.of("OE", pos(line.getKey().get(0)), "",
                                line.getKey().get(1), money(line.getValue()), "0.00", "")));
    }

    String cdnr(List<CreditNote> notes) {
        return csv("GSTIN/UIN of Recipient,Receiver Name,Note Number,Note Date,Note Type,Place Of Supply,"
                + "Reverse Charge,Note Supply Type,Note Value,Applicable % of Tax Rate,Rate,Taxable Value,Cess Amount",
                notes.stream().filter(note -> note.invoice().section() == Section.B2B).map(note -> List.of(
                        note.invoice().buyerGstin(), note.invoice().buyerName(), note.number(),
                        date(note.issuedOn()), "C", pos(note.invoice().placeOfSupply()), "N",
                        "Regular B2B", money(note.total()), "", rate(note.invoice().rate()), money(note.taxable()),
                        "0.00")));
    }

    String cdnur(List<CreditNote> notes) {
        return csv("UR Type,Note Number,Note Date,Note Type,Place Of Supply,Note Value,Applicable % of Tax Rate,Rate,"
                + "Taxable Value,Cess Amount",
                notes.stream().filter(note -> note.invoice().section() == Section.B2CL).map(note -> List.of(
                        "B2CL", note.number(), date(note.issuedOn()), "C",
                        pos(note.invoice().placeOfSupply()), money(note.total()), "",
                        rate(note.invoice().rate()), money(note.taxable()), "0.00")));
    }

    /** By SAC and rate, for buyers with a GSTIN or without, net of credit notes. */
    static String hsn(List<Invoice> invoices, List<CreditNote> notes, boolean registered) {
        record Line(BigDecimal value, BigDecimal taxable, BigDecimal igst, BigDecimal cgst, BigDecimal sgst) {
            Line plus(Line other) {
                return new Line(value.add(other.value), taxable.add(other.taxable), igst.add(other.igst),
                        cgst.add(other.cgst), sgst.add(other.sgst));
            }
        }
        Map<List<String>, Line> lines = new LinkedHashMap<>();
        invoices.stream()
                .filter(invoice -> invoice.section() != Section.REVIEW && invoice.sac() != null
                        && (invoice.section() == Section.B2B) == registered)
                .forEach(invoice -> lines.merge(List.of(invoice.sac(), rate(invoice.rate())),
                        new Line(invoice.total(), invoice.taxable(), zero(invoice.igst()), zero(invoice.cgst()),
                                zero(invoice.sgst())), Line::plus));
        notes.stream()
                .filter(note -> note.invoice().section() != Section.REVIEW && note.invoice().sac() != null
                        && (note.invoice().section() == Section.B2B) == registered)
                .forEach(note -> lines.merge(List.of(note.invoice().sac(), rate(note.invoice().rate())),
                        new Line(note.total().negate(), note.taxable().negate(), zero(note.igst()).negate(),
                                zero(note.cgst()).negate(), zero(note.sgst()).negate()), Line::plus));
        return csv("HSN,Description,UQC,Total Quantity,Total Value,Rate,Taxable Value,Integrated Tax Amount,"
                + "Central Tax Amount,State/UT Tax Amount,Cess Amount",
                lines.entrySet().stream().map(line -> List.of(line.getKey().get(0), "Software subscription", "NA",
                        "0", money(line.getValue().value()), line.getKey().get(1), money(line.getValue().taxable()),
                        money(line.getValue().igst()), money(line.getValue().cgst()), money(line.getValue().sgst()),
                        "0.00")));
    }

    /** Each series of numbers used in the month: its first and last, how many, and how many were cancelled. */
    static String docs(Month data) {
        List<List<String>> rows = new ArrayList<>();
        series(data.invoices(), Invoice::number, Invoice::cancelled).forEach(row -> rows.add(
                Stream.concat(Stream.of("Invoices for outward supply"), row.stream()).toList()));
        series(data.creditNotes(), CreditNote::number, note -> false).forEach(row -> rows.add(
                Stream.concat(Stream.of("Credit Note"), row.stream()).toList()));
        return csv("Nature of Document,Sr. No. From,Sr. No. To,Total Number,Cancelled", rows.stream());
    }

    private static <T> List<List<String>> series(List<T> documents, Function<T, String> number,
            java.util.function.Predicate<T> cancelled) {
        Map<String, List<T>> bySeries = documents.stream().collect(Collectors.groupingBy(
                document -> seriesOf(number.apply(document)), LinkedHashMap::new, Collectors.toList()));
        return bySeries.values().stream().map(members -> {
            List<String> numbers = members.stream().map(number).sorted().toList();
            long distinct = numbers.stream().distinct().count();
            return List.of(numbers.getFirst(), numbers.getLast(), String.valueOf(distinct),
                    String.valueOf(members.stream().filter(cancelled).count()));
        }).toList();
    }

    private static String seriesOf(String number) {
        int last = number.lastIndexOf('-');
        return last < 0 ? "" : number.substring(0, last);
    }

    String register(Month data) {
        Stream<List<String>> invoices = data.invoices().stream().map(invoice -> List.of("Invoice", invoice.number(),
                date(invoice.issuedOn()), invoice.organisation(), invoice.buyerName(), text(invoice.buyerGstin()),
                pos(invoice.placeOfSupply()), text(invoice.treatment()),
                invoice.cancelled() ? "Cancelled" : invoice.section().name(), rate(invoice.rate()),
                money(invoice.taxable()), money(invoice.cgst()), money(invoice.sgst()), money(invoice.igst()),
                money(invoice.tax()), money(invoice.total()), invoice.status(), ""));
        Stream<List<String>> notes = data.creditNotes().stream().map(note -> List.of("Credit note", note.number(),
                date(note.issuedOn()), note.organisation(), note.invoice().buyerName(),
                text(note.invoice().buyerGstin()), pos(note.invoice().placeOfSupply()),
                text(note.invoice().treatment()), creditSection(note), rate(note.invoice().rate()),
                money(note.taxable()), money(note.cgst()), money(note.sgst()), money(note.igst()), money(note.tax()),
                money(note.total()), "ISSUED", note.invoice().number()));
        return csv("Document,Number,Date,Organisation,Buyer,Buyer GSTIN,Place of supply,Treatment,Section,Rate,"
                + "Taxable value,CGST,SGST,IGST,GST,Total,Status,Against invoice", Stream.concat(invoices, notes));
    }

    private static String creditSection(CreditNote note) {
        return switch (note.invoice().section()) {
            case B2B -> "CDNR";
            case B2CL -> "CDNUR";
            case B2CS -> "B2CS";
            case REVIEW -> "REVIEW";
        };
    }

    /** What keeps a document out of the return, or would make the return refuse it. */
    static List<List<String>> problems(Month data) {
        List<List<String>> problems = new ArrayList<>();
        for (Invoice invoice : data.invoices()) {
            if (invoice.cancelled()) {
                problems.add(List.of(invoice.number(), invoice.organisation(),
                        "Cancelled: counted in docs.csv, left out of the tables"));
                continue;
            }
            if (invoice.section() == Section.REVIEW) {
                problems.add(List.of(invoice.number(), invoice.organisation(), invoice.placeOfSupply() == null
                        ? "No place of supply: left out of the return"
                        : "GST was not split into CGST and SGST or IGST, because the seller's GSTIN was not set when it"
                                + " was issued: left out of the return"));
            }
            if (invoice.sac() == null) {
                problems.add(List.of(invoice.number(), invoice.organisation(), NO_SAC));
            }
            if (invoice.repeated()) {
                problems.add(List.of(invoice.number(), invoice.organisation(),
                        "Another invoice has the same number, which the return refuses"));
            }
        }
        for (CreditNote note : data.creditNotes()) {
            if (note.invoice().section() == Section.REVIEW) {
                problems.add(List.of(note.number(), note.organisation(),
                        "Against invoice " + note.invoice().number() + ", which is not in a return: left out"));
            }
            if (note.repeated()) {
                problems.add(List.of(note.number(), note.organisation(),
                        "Another credit note has the same number, which the return refuses"));
            }
        }
        return problems;
    }

    static String review(Month data) {
        return csv("Number,Organisation,What to look at", problems(data).stream());
    }

    private String readme(YearMonth month, Month data) {
        String seller = sellerGstin == null || sellerGstin.isBlank() ? "not set (BILLING_SELLER_GSTIN)" : sellerGstin;
        return """
                GST return for %s, made %s.
                Seller GSTIN: %s
                Invoices: %d. Credit notes: %d. To look at before filing: %d (review.csv).

                b2b.csv, b2cl.csv, b2cs.csv, cdnr.csv, cdnur.csv, hsn(b2b).csv, hsn(b2c).csv and docs.csv follow the
                CSV layout of the GSTR-1 offline tool, a file for each table. Check them against the tool's current
                version before importing.

                - B2B: buyers with a GSTIN. B2C Large: inter-state invoices above Rs %s to buyers without one. B2C
                  Small: the rest, one line for each place of supply and rate, less the month's credit notes on them.
                - CDNR and CDNUR: credit notes against B2B and B2C Large invoices.
                - HSN: by SAC code and rate, less credit notes.
                - docs: each series of numbers used, with cancelled invoices.
                - register.csv: every invoice and credit note issued in the month, with the section it went to.
                - review.csv: what was left out or would be refused, and why.

                Not covered: exemptions, SEZ supplies, exports, reverse charge, amendments and advances.
                Have an accountant confirm the return before filing.
                """.formatted(month, LocalDate.now(), seller, data.invoices().size(), data.creditNotes().size(),
                problems(data).size(), B2CL_ABOVE.toPlainString());
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String csv(String header, Stream<List<String>> rows) {
        return header + "\n" + rows.map(row -> row.stream().map(GstReturn::cell).collect(Collectors.joining(",")))
                .map(line -> line + "\n").collect(Collectors.joining());
    }

    /** Quoted only when needed; a leading formula character is neutralised, as in every other export. */
    static String cell(String value) {
        String text = Objects.requireNonNullElse(value, "");
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !text.matches("-?[0-9.]+")) {
            text = "'" + text;
        }
        return text.matches(".*[,\"\\n\\r].*") ? "\"" + text.replace("\"", "\"\"") + "\"" : text;
    }

    /** As a GST return writes a place of supply: 29-Karnataka. */
    private String pos(String code) {
        return code == null ? "" : places.nameOf(code).map(name -> code + "-" + name).orElse(code);
    }

    private static String date(LocalDate value) {
        return value == null ? "" : DATE.format(value);
    }

    private static String money(BigDecimal value) {
        return value == null ? "" : value.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    private static String rate(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    private static BigDecimal zero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
