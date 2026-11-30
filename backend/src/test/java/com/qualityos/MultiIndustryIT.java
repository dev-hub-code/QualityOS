package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** What lets one system serve different industries: serials by product, packs, yields and certificates. */
class MultiIndustryIT extends TraceabilityFixture {

    /** More plants than a trial allows. */
    @BeforeEach
    void enterprise() {
        asDatabaseSuperuser().update("""
                UPDATE subscriptions SET plan_id = (SELECT id FROM subscription_plans WHERE code = 'ENTERPRISE')
                WHERE tenant_id = ?
                """, owner.tenantId());
    }

    private ResultActions saveProduct(Map<String, Object> rules) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("code", code(), "name", "Pump", "productType", "FINISHED",
                "uomId", unitId(owner, "PCS")));
        request.putAll(rules);
        return as(owner, postJson("/api/v1/products", request));
    }

    private String product(Map<String, Object> rules) throws Exception {
        return idOf(body(saveProduct(rules).andExpect(status().isCreated())));
    }

    private ResultActions finish(String batch, String quantity, Map<String, Object> more) throws Exception {
        Map<String, Object> request = new HashMap<>(Map.of("producedQuantity", quantity));
        request.putAll(more);
        return as(owner, postJson("/api/v1/production-batches/" + batch + "/complete", request));
    }

    /** A released batch of ten, with a serial number for each when asked. */
    private String made(String product, List<String> serials) throws Exception {
        String batch = JsonPath.read(body(as(owner, postJson("/api/v1/production-batches", Map.of(
                "productId", product, "facilityId", facility(owner), "plannedQuantity", "10")))
                .andExpect(status().isCreated())), "$.data.batch.id");
        consumeLot(batch, releasedLot("10").id(), "10").andExpect(status().isOk());
        finish(batch, "10", Map.of()).andExpect(status().isOk());
        if (!serials.isEmpty()) {
            addSerials(batch, serials).andExpect(status().isOk());
        }
        inspectBatch(batch, "FQC", "20.0", "ACCEPT");
        return batch;
    }

    private ResultActions addSerials(String batch, List<String> serials) throws Exception {
        return as(owner, postJson("/api/v1/production-batches/" + batch + "/serials", Map.of("serialNumbers", serials)));
    }

    private static List<String> serials(int count) {
        String prefix = "SN-" + System.nanoTime() + "-";
        return IntStream.rangeClosed(1, count).mapToObj(i -> prefix + i).toList();
    }

    private String place(String batch) throws Exception {
        return JsonPath.read(body(as(owner, get("/api/v1/production-batches/" + batch))), "$.data.batch.facilityId");
    }

    private ResultActions send(String batch, String quantity, Map<String, Object> more) throws Exception {
        Map<String, Object> line = new HashMap<>(Map.of("batchId", batch, "quantity", quantity));
        line.putAll(more);
        return as(owner, postJson("/api/v1/stock-transfers", Map.of("fromFacilityId", place(batch),
                "toFacilityId", facility(owner), "sentOn", TODAY, "items", List.of(line))));
    }

    private String receiveTransfer(String transfer, String batch) throws Exception {
        as(owner, postJson("/api/v1/stock-transfers/" + transfer + "/receive", Map.of("receivedOn", TODAY)))
                .andExpect(status().isOk());
        return asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM production_batches WHERE transferred_from_id = ?::uuid", String.class, batch);
    }

    private ResultActions dispatchIn(String batch, String quantity, String unit) throws Exception {
        return as(owner, postJson("/api/v1/dispatches", Map.of("customerId", customer(), "dispatchedOn", TODAY,
                "items", List.of(Map.of("productionBatchId", batch, "quantity", quantity, "uomId", unit)))));
    }

    /** A carton of five, for one product. */
    private String cartonOf(String product) throws Exception {
        String carton = idOf(body(as(owner, postJson("/api/v1/units", Map.of("code", "C" + code(), "name", "Carton")))
                .andExpect(status().isCreated())));
        as(owner, postJson("/api/v1/items/" + product + "/unit-conversions", Map.of("uomId", carton, "factor", "5")))
                .andExpect(status().is2xxSuccessful());
        return carton;
    }

    // Serial numbers

    @Test
    void aProductThatAlwaysHasSerialNumbersLeavesOnlyByNumber() throws Exception {
        String batch = made(product(Map.of("serialTracking", "ALWAYS")), List.of());
        dispatch(customer(), batch, "1", List.of()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("tracked by serial number")));
        send(batch, "1", Map.of()).andExpect(status().isUnprocessableContent());
        List<String> serials = serials(10);
        addSerials(batch, serials).andExpect(status().isOk());
        dispatch(customer(), batch, "1", serials.subList(0, 1)).andExpect(status().isCreated());
    }

    /** One number would make every unit need one, and the rest of the batch could never leave. */
    @Test
    void aProductWithoutSerialNumbersIsNeverGivenOne() throws Exception {
        String batch = made(product(Map.of("serialTracking", "NEVER")), List.of());
        addSerials(batch, serials(1)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("do not have serial numbers")));
        as(owner, get("/api/v1/production-batches/" + batch)).andExpect(jsonPath("$.data.takesSerials").value(false));
        dispatch(customer(), batch, "10", List.of()).andExpect(status().isCreated());
    }

    @Test
    void weighedGoodsTakeNoSerialNumbersAndLeaveByWeight() throws Exception {
        String batch = made(product(Map.of("uomId", unitId(owner, "KG"))), List.of());
        addSerials(batch, serials(1)).andExpect(status().isUnprocessableContent());
        // As one given a number before that was refused.
        asDatabaseSuperuser().update("INSERT INTO finished_products (id, tenant_id, serial_number, production_batch_id, created_at) "
                + "SELECT gen_random_uuid(), tenant_id, ?, id, now() FROM production_batches WHERE id = ?::uuid",
                serials(1).getFirst(), batch);
        dispatch(customer(), batch, "2.5", List.of()).andExpect(status().isCreated());
    }

    @Test
    void aCountedProductTakesSerialNumbers() throws Exception {
        as(owner, get("/api/v1/production-batches/" + made(product(Map.of()), List.of())))
                .andExpect(jsonPath("$.data.takesSerials").value(true));
    }

    @Test
    void onlyCountedProductsHaveSerialNumbers() throws Exception {
        saveProduct(Map.of("serialTracking", "ALWAYS", "uomId", unitId(owner, "KG")))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void aWorkOrderAsksForSerialNumbersAsTheProductSays() throws Exception {
        for (boolean organisation : new boolean[] {false, true}) {
            as(owner, put("/api/v1/manufacturing/settings").contentType("application/json")
                    .content(json.writeValueAsString(Map.of("manufacturingModel", "DISCRETE", "separateApprover", true,
                            "serialTracking", organisation)))).andExpect(status().isOk());
            assertThat(serialsRequired("ALWAYS")).isTrue();
            assertThat(serialsRequired("NEVER")).isFalse();
            assertThat(serialsRequired("ORGANISATION")).isEqualTo(organisation);
        }
    }

    private boolean serialsRequired(String rule) throws Exception {
        String order = JsonPath.read(body(as(owner, postJson("/api/v1/manufacturing/work-orders", Map.of(
                        "productId", product(Map.of("serialTracking", rule)), "facilityId", facility(owner),
                        "quantity", "5", "plannedStart", TODAY, "plannedEnd", TODAY)))
                .andExpect(status().isCreated())), "$.data.workOrder.id");
        return JsonPath.read(body(as(owner, get("/api/v1/manufacturing/work-orders/" + order + "/completion"))
                .andExpect(status().isOk())), "$.data.serialsRequired");
    }

    @Test
    void unitsSentToAnotherPlantTakeTheirSerialNumbersWithThem() throws Exception {
        List<String> serials = serials(10);
        String batch = made(product(Map.of()), serials);
        send(batch, "4", Map.of()).andExpect(status().isUnprocessableContent());
        send(batch, "4", Map.of("serialNumbers", serials.subList(0, 3))).andExpect(status().isUnprocessableContent());
        String transfer = idOf(body(send(batch, "4", Map.of("serialNumbers", serials.subList(0, 4)))
                .andExpect(status().isCreated())));
        // On its way, a unit is at neither plant.
        dispatch(customer(), batch, "1", serials.subList(0, 1)).andExpect(status().isUnprocessableContent());
        send(batch, "1", Map.of("serialNumbers", serials.subList(0, 1))).andExpect(status().isUnprocessableContent());
        String there = receiveTransfer(transfer, batch);
        dispatch(customer(), batch, "1", serials.subList(0, 1)).andExpect(status().isUnprocessableContent());
        dispatch(customer(), there, "1", List.of()).andExpect(status().isUnprocessableContent());
        dispatch(customer(), there, "1", serials.subList(5, 6)).andExpect(status().isUnprocessableContent());
        dispatch(customer(), there, "1", serials.subList(0, 1)).andExpect(status().isCreated());
        dispatch(customer(), batch, "6", serials.subList(4, 10)).andExpect(status().isCreated());
        // The six that stayed all have numbers, so no more are made up for the four that left.
        addSerials(batch, serials(1)).andExpect(status().isUnprocessableContent());
    }

    @Test
    void aCancelledTransferGivesTheUnitsBack() throws Exception {
        List<String> serials = serials(10);
        String batch = made(product(Map.of()), serials);
        String transfer = idOf(body(send(batch, "4", Map.of("serialNumbers", serials.subList(0, 4)))
                .andExpect(status().isCreated())));
        as(owner, postJson("/api/v1/stock-transfers/" + transfer + "/cancel", Map.of("reason", "Never left")))
                .andExpect(status().isOk());
        dispatch(customer(), batch, "10", serials).andExpect(status().isCreated());
    }

    @Test
    void serialisedGoodsComeBackByNumber() throws Exception {
        List<String> serials = serials(10);
        String batch = made(product(Map.of()), serials);
        String sent = body(dispatch(customer(), batch, "10", serials).andExpect(status().isCreated()));
        ship(idOf(sent)).andExpect(status().isOk());
        for (boolean named : new boolean[] {false, true}) {
            as(owner, postJson("/api/v1/dispatches/" + idOf(sent) + "/reversals", Map.of("returnReference", code(),
                    "reversalDate", TODAY, "reason", "Faulty", "items", List.of(Map.of(
                            "dispatchItemId", JsonPath.read(sent, "$.data.lines[0].id"), "quantity", "1",
                            "serialNumbers", named ? serials.subList(0, 1) : List.of())))))
                    .andExpect(named ? status().isCreated() : status().isUnprocessableContent());
        }
    }

    // Packs

    @Test
    void ordersDispatchesTransfersAndReturnsTakeTheProductsOwnPacks() throws Exception {
        String product = product(Map.of());
        String carton = cartonOf(product);
        String pallet = idOf(body(as(owner, postJson("/api/v1/units", Map.of("code", "P" + code(), "name", "Pallet")))
                .andExpect(status().isCreated())));
        String batch = made(product, List.of());
        dispatchIn(batch, "1", pallet).andExpect(status().isUnprocessableContent());
        dispatchIn(batch, "0.5", carton).andExpect(status().isUnprocessableContent());
        dispatchIn(batch, "3", carton).andExpect(status().isUnprocessableContent());
        String sent = body(dispatchIn(batch, "1", carton).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.lines[0].quantity").value("5.000000"))
                .andExpect(jsonPath("$.data.lines[0].entered").value(containsString("1 C"))));
        ship(idOf(sent)).andExpect(status().isOk());
        as(owner, postJson("/api/v1/dispatches/" + idOf(sent) + "/reversals", Map.of("returnReference", code(),
                        "reversalDate", TODAY, "reason", "Crushed", "items", List.of(Map.of("uomId", carton,
                                "dispatchItemId", JsonPath.read(sent, "$.data.lines[0].id"), "quantity", "1")))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.items[0].quantity").value("5.000000"))
                .andExpect(jsonPath("$.data.items[0].entered").value(containsString("1 C")));
        as(owner, postJson("/api/v1/dispatches/" + idOf(sent) + "/reversals", Map.of("returnReference", code(),
                        "reversalDate", TODAY, "reason", "Crushed", "items", List.of(Map.of("uomId", carton,
                                "dispatchItemId", JsonPath.read(sent, "$.data.lines[0].id"), "quantity", "1")))))
                .andExpect(status().isUnprocessableContent());
        send(batch, "1", Map.of("uomId", carton)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.items[0].quantity").value("5.000000"))
                .andExpect(jsonPath("$.data.items[0].entered").value(containsString("1 C")));
        as(owner, postJson("/api/v1/manufacturing/work-orders", Map.of("productId", product,
                        "facilityId", facility(owner), "quantity", "4", "uomId", carton, "plannedStart", TODAY,
                        "plannedEnd", TODAY))).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.workOrder.quantity").value(containsString("20")))
                .andExpect(jsonPath("$.data.workOrder.entered").value(containsString("4 C")));
    }

    @Test
    void theUnitsOfAnItemAreInTheSameOrderAsEveryUnit() throws Exception {
        String product = product();
        for (int i = 0; i < 8; i++) {
            cartonOf(product);
        }
        List<String> all = JsonPath.read(body(as(owner, get("/api/v1/units"))), "$.data[*].id");
        List<String> own = JsonPath.read(body(as(owner, get("/api/v1/items/" + product + "/units"))),
                "$.data.enterableUnitIds");
        assertThat(own).hasSizeGreaterThan(8).isEqualTo(all.stream().filter(own::contains).toList());
    }

    /** An order is edited as it was typed, so its carton keeps its meaning for as long as the order can change. */
    @Test
    void anOrderBeingEditedKeepsThePackItWasTypedIn() throws Exception {
        String product = product();
        String carton = cartonOf(product);
        Map<String, Object> order = Map.of("productId", product, "facilityId", facility(owner), "quantity", "4",
                "uomId", carton, "plannedStart", TODAY, "plannedEnd", TODAY);
        String created = body(as(owner, postJson("/api/v1/manufacturing/work-orders", order))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.workOrder.enteredQuantity").value(containsString("4")))
                .andExpect(jsonPath("$.data.workOrder.enteredUomId").value(carton)));
        String path = "/api/v1/manufacturing/work-orders/" + JsonPath.read(created, "$.data.workOrder.id");
        as(owner, put(path).contentType("application/json").content(json.writeValueAsString(order)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.workOrder.entered").value(containsString("4 C")));
        String rule = JsonPath.read(body(as(owner, get("/api/v1/items/" + product + "/units"))),
                "$.data.conversions[0].id");
        String conversion = "/api/v1/items/" + product + "/unit-conversions/" + rule;
        as(owner, delete(conversion)).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("work orders not yet approved")));
        as(owner, postJson(path + "/cancel", Map.of("reason", "Not needed", "note", "Not needed")))
                .andExpect(status().isOk());
        as(owner, delete(conversion)).andExpect(status().isOk());
    }

    @Test
    void batchesArePlannedAndCompletedInPacks() throws Exception {
        String product = product(Map.of());
        String carton = cartonOf(product);
        String batch = JsonPath.read(body(as(owner, postJson("/api/v1/production-batches", Map.of("productId", product,
                        "facilityId", facility(owner), "plannedQuantity", "2", "uomId", carton)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.batch.plannedQuantity").value(containsString("10")))), "$.data.batch.id");
        consumeLot(batch, releasedLot("10").id(), "10").andExpect(status().isOk());
        finish(batch, "2", Map.of("uomId", carton)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.batch.producedQuantity").value(containsString("10")));
    }

    @Test
    void aQuantityInTheProductsOwnUnitIsShownOnce() throws Exception {
        String batch = made(product(Map.of()), List.of());
        dispatchIn(batch, "2", unitId(owner, "PCS")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.lines[0].entered").isEmpty());
    }

    // Yield

    @Test
    void aYieldOutsideWhatIsExpectedNeedsAReason() throws Exception {
        saveProduct(Map.of("yieldMinPercent", "90")).andExpect(status().isUnprocessableContent());
        saveProduct(Map.of("yieldMinPercent", "110", "yieldMaxPercent", "90")).andExpect(status().isUnprocessableContent());
        String product = product(Map.of("yieldMinPercent", "90", "yieldMaxPercent", "110"));
        for (String[] each : new String[][] {{"8", "no"}, {"9", "yes"}, {"11", "yes"}, {"12", "no"}}) {
            String batch = JsonPath.read(body(as(owner, postJson("/api/v1/production-batches", Map.of("productId", product,
                    "facilityId", facility(owner), "plannedQuantity", "10"))).andExpect(status().isCreated())),
                    "$.data.batch.id");
            consumeLot(batch, releasedLot("10").id(), "10").andExpect(status().isOk());
            if ("no".equals(each[1])) {
                finish(batch, each[0], Map.of()).andExpect(status().isUnprocessableContent())
                        .andExpect(jsonPath("$.error.message").value(containsString("90% to 110% is expected")));
                finish(batch, each[0], Map.of("yieldReason", "Filter change")).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.batch.yieldReason").value("Filter change"));
            } else {
                finish(batch, each[0], Map.of()).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.batch.yieldReason").isEmpty());
            }
        }
    }

    // Certificates

    private ResultActions certificate(Session who, String query) throws Exception {
        return as(who, get("/api/v1/inspections/certificate.pdf?" + query));
    }

    private String text(ResultActions result) throws Exception {
        byte[] content = result.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var document = Loader.loadPDF(content)) {
            return new PDFTextStripper().getText(document);
        }
    }

    @Test
    void aReleasedBatchHasACertificateWithItsResultsAndItsCustomer() throws Exception {
        String batch = made(product(Map.of("shelfLifeDays", 365)), List.of());
        String plain = text(certificate(owner, "batchId=" + batch));
        assertThat(plain).contains("Certificate of analysis", numberOf(batch), "Use by", "19.9 to 20.1", "Conforms")
                .doesNotContain("Customer", "made as");
        String sent = idOf(body(dispatch(customer(), batch, "3", List.of()).andExpect(status().isCreated())));
        assertThat(text(certificate(owner, "batchId=" + batch + "&dispatchId=" + sent)))
                .contains("Tata Motors", "3 PCS");
        String other = made(product(Map.of()), List.of());
        assertThat(text(certificate(owner, "batchId=" + other))).doesNotContain("Use by");
        certificate(owner, "batchId=" + other + "&dispatchId=" + sent).andExpect(status().isUnprocessableContent());
        certificate(register(), "batchId=" + batch).andExpect(status().isNotFound());
    }

    @Test
    void anExpiredBatchsCertificateSaysItExpired() throws Exception {
        String batch = made(product(Map.of("shelfLifeDays", 365)), List.of());
        assertThat(text(certificate(owner, "batchId=" + batch))).doesNotContain("expired");
        asDatabaseSuperuser().update("UPDATE production_batches SET expiry_date = current_date - 1 WHERE id = ?::uuid",
                batch);
        assertThat(text(certificate(owner, "batchId=" + batch)))
                .contains("EXPIRED. This batch expired on", "Expired on", "no longer be used or dispatched", "Conforms")
                .doesNotContain("Use by");
    }

    // Serial corrections

    private ResultActions correct(Session who, String batch, List<String> wrong, List<String> right) throws Exception {
        return as(who, postJson("/api/v1/material-corrections", Map.of("productionBatchId", batch,
                "serialNumbers", wrong, "correctedSerialNumbers", right, "reason", "Typed from the wrong sheet")));
    }

    private ResultActions decide(Session who, String id, String step) throws Exception {
        return as(who, postJson("/api/v1/material-corrections/" + id + "/" + step,
                Map.of("note", "Checked", "impactAcknowledged", true)));
    }

    private String submitted(String batch, List<String> wrong, List<String> right) throws Exception {
        String id = idOf(body(correct(owner, batch, wrong, right).andExpect(status().isCreated())));
        decide(owner, id, "submit").andExpect(status().isOk());
        return id;
    }

    private List<String> serialsOf(String batch) throws Exception {
        return JsonPath.read(body(as(owner, get("/api/v1/production-batches/" + batch))), "$.data.serialNumbers");
    }

    @Test
    void wrongSerialNumbersAreReplacedOnceSomeoneElseApproves() throws Exception {
        List<String> serials = serials(10);
        List<String> wrong = serials.subList(0, 2);
        List<String> right = serials(2);
        String batch = made(product(Map.of("serialTracking", "ALWAYS")), serials);
        Session approver = addMember(owner, "QUALITY_MANAGER");
        String id = submitted(batch, wrong, right);
        decide(owner, id, "approve").andExpect(status().isUnprocessableContent());
        assertThat(serialsOf(batch)).containsAll(wrong);
        decide(approver, id, "approve").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.changes[0].originalValue").value(String.join(", ", wrong)))
                .andExpect(jsonPath("$.data.changes[0].correctedValue").value(String.join(", ", right)));
        assertThat(serialsOf(batch)).hasSize(10).containsAll(right).doesNotContainAnyElementsOf(wrong);
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*) FROM audit_logs WHERE tenant_id = ? "
                + "AND action = 'SERIALS_CORRECTED'", Long.class, owner.tenantId())).isEqualTo(1);
        as(owner, get("/api/v1/material-corrections/" + id)).andExpect(jsonPath("$.data.targetType").value("SERIALS"));
    }

    @Test
    void aSerialNumberThatHasLeftSinceIsNotCorrected() throws Exception {
        List<String> serials = serials(10);
        String batch = made(product(Map.of("serialTracking", "ALWAYS")), serials);
        String id = submitted(batch, serials.subList(0, 1), List.of());
        dispatch(customer(), batch, "1", serials.subList(0, 1)).andExpect(status().isCreated());
        decide(addMember(owner, "QUALITY_MANAGER"), id, "approve").andExpect(status().isUnprocessableContent());
        correct(owner, batch, serials.subList(0, 1), List.of()).andExpect(status().isUnprocessableContent());
        assertThat(serialsOf(batch)).contains(serials.getFirst());
    }

    @Test
    void onlyUsableCorrectionsOfABatchsOwnSerialNumbersAreTaken() throws Exception {
        List<String> serials = serials(10);
        String batch = made(product(Map.of("serialTracking", "ALWAYS")), serials);
        List<String> elsewhere = serials(1);
        made(product(Map.of("serialTracking", "ALWAYS")), elsewhere);
        correct(owner, batch, elsewhere, List.of()).andExpect(status().isUnprocessableContent());
        correct(owner, batch, serials.subList(0, 1), elsewhere).andExpect(status().isConflict());
        correct(owner, batch, serials.subList(0, 2), serials(1)).andExpect(status().isUnprocessableContent());
        correct(owner, batch, List.of(), List.of()).andExpect(status().isUnprocessableContent());
        correct(owner, batch, List.of(serials.get(0), serials.get(0)), List.of())
                .andExpect(status().isUnprocessableContent());
        correct(addMember(owner, "PRODUCTION_MANAGER"), batch, serials.subList(0, 1), List.of())
                .andExpect(status().isForbidden());
        correct(register(), batch, serials.subList(0, 1), List.of()).andExpect(status().isNotFound());
        Session elsewhereOnly = addMember(owner, "QUALITY_MANAGER");
        limit(elsewhereOnly, facility(owner));
        correct(elsewhereOnly, batch, serials.subList(0, 1), List.of()).andExpect(status().isNotFound());
        as(owner, postJson("/api/v1/recalls", Map.of("batchNumbers", List.of(numberOf(batch)), "recallDate", TODAY,
                "reason", "Leak", "instructions", "Return"))).andExpect(status().is2xxSuccessful());
        correct(owner, batch, serials.subList(0, 1), List.of()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("under recall")));
    }

    // Data checks

    private void found(Session who, String code, int total) throws Exception {
        as(who, get("/api/v1/data-checks")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.code=='" + code + "')].total").value(total));
    }

    @Test
    void recordsThatDoNotMeetTheRulesAreFoundAndPutRight() throws Exception {
        String stray = made(product(Map.of("serialTracking", "NEVER")), List.of());
        List<String> unwanted = serials(2);
        unwanted.forEach(serial -> asDatabaseSuperuser().update("INSERT INTO finished_products (id, tenant_id, "
                + "serial_number, production_batch_id, created_at) SELECT gen_random_uuid(), tenant_id, ?, id, now() "
                + "FROM production_batches WHERE id = ?::uuid", serial, stray));
        String partial = made(product(Map.of("serialTracking", "ALWAYS")), serials(9));
        String undated = made(product(Map.of("shelfLifeDays", 30)), List.of());
        asDatabaseSuperuser().update("UPDATE production_batches SET expiry_date = NULL WHERE id = ?::uuid", undated);
        String behind = made(product(Map.of("serialTracking", "ALWAYS")), serials(10));
        asDatabaseSuperuser().update("UPDATE production_batches SET transferred_quantity = 4 WHERE id = ?::uuid", behind);
        for (String code : List.of("SERIALS_NOT_WANTED", "SERIALS_INCOMPLETE", "BATCH_WITHOUT_EXPIRY",
                "SERIALS_LEFT_BEHIND")) {
            found(owner, code, 1);
        }
        found(owner, "BREAKDOWN_NOT_ON_MACHINE", 0);
        as(owner, get("/api/v1/data-checks"))
                .andExpect(jsonPath("$.data[?(@.code=='SERIALS_INCOMPLETE')].records[0].detail")
                        .value(containsStringIn("9 of 10 on hand have one")));
        // Only their own plant's, only their own organisation's, and only for those who may put them right.
        Session local = addMember(owner, "PRODUCTION_MANAGER");
        limit(local, place(partial));
        found(local, "SERIALS_INCOMPLETE", 1);
        found(local, "SERIALS_NOT_WANTED", 0);
        found(register(), "SERIALS_INCOMPLETE", 0);
        as(addMember(owner, "VIEWER"), get("/api/v1/data-checks")).andExpect(status().isForbidden());
        // A product without serial numbers may only lose them.
        correct(owner, stray, unwanted, serials(2)).andExpect(status().isUnprocessableContent());
        decide(addMember(owner, "QUALITY_MANAGER"), submitted(stray, unwanted, List.of()), "approve")
                .andExpect(status().isOk());
        assertThat(serialsOf(stray)).isEmpty();
        found(owner, "SERIALS_NOT_WANTED", 0);
    }

    private static org.hamcrest.Matcher<Iterable<? super String>> containsStringIn(String text) {
        return org.hamcrest.Matchers.hasItem(containsString(text));
    }

    @Test
    void aBatchWaitingRejectedOrRecalledHasNoCertificate() throws Exception {
        String waiting = startBatch(product());
        certificate(owner, "batchId=" + waiting).andExpect(status().isUnprocessableContent());
        String batch = made(product(Map.of()), List.of());
        as(owner, postJson("/api/v1/recalls", Map.of("batchNumbers", List.of(numberOf(batch)), "recallDate", TODAY,
                "reason", "Leak", "instructions", "Return"))).andExpect(status().is2xxSuccessful());
        certificate(owner, "batchId=" + batch).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("under recall")));
    }

    @Test
    void goodsFromAnotherPlantAreCertifiedByWhereTheyWereMade() throws Exception {
        String batch = made(product(Map.of()), List.of());
        String there = receiveTransfer(idOf(body(send(batch, "4", Map.of()).andExpect(status().isCreated()))), batch);
        Session local = addMember(owner, "QUALITY_MANAGER");
        limit(local, place(there));
        assertThat(text(certificate(local, "batchId=" + there))).contains("made as " + numberOf(batch), "Conforms");
        certificate(local, "batchId=" + batch).andExpect(status().isNotFound());
        // Held where it was made, it is certified nowhere.
        asDatabaseSuperuser().update("UPDATE production_batches SET status = 'ON_HOLD' WHERE id = ?::uuid", batch);
        certificate(local, "batchId=" + there).andExpect(status().isUnprocessableContent());
    }

    @Test
    void aBatchReleasedInSpiteOfAFailureSaysSo() throws Exception {
        String batch = startBatch(product());
        consumeLot(batch, releasedLot("50").id(), "50").andExpect(status().isOk());
        complete(batch, "50").andExpect(status().isOk());
        String path = "/api/v1/inspections/" + idOf(body(inspect("productionBatchId", batch, "FQC").andExpect(status().isCreated())));
        as(owner, postJson(path + "/execute", Map.of("results", List.of(
                Map.of("parameterCode", "DIA", "sampleNumber", 1, "valueNumeric", "21.0"))))).andExpect(status().isOk());
        as(owner, postJson(path + "/submit", Map.of())).andExpect(status().isOk());
        as(manager, postJson(path + "/approve", Map.of())).andExpect(status().isOk());
        as(manager, postJson(path + "/disposition", Map.of("disposition", "CONDITIONAL_ACCEPTANCE", "note", "Agreed")))
                .andExpect(status().isOk());
        assertThat(text(certificate(owner, "batchId=" + batch))).contains("Does not conform", "conditional acceptance").doesNotContain("Conforms");
    }

    /** A final template whose one parameter has no rule to pass or fail it. */
    private String reviewerDecides() throws Exception {
        return reviewerDecides(List.of());
    }

    private String reviewerDecides(List<Map<String, Object>> more) throws Exception {
        List<Map<String, Object>> parameters = new java.util.ArrayList<>(more);
        parameters.add(Map.of("code", "DIA", "name", "Finish", "dataType", "TEXT", "criticality", "MAJOR",
                "mandatory", true, "perSample", true, "evidenceRequired", false));
        String template = JsonPath.read(body(as(owner, postJson("/api/v1/inspection-templates", Map.of("code", code(),
                "name", "Look", "inspectionType", "FQC"))).andExpect(status().isCreated())), "$.data.template.id");
        String path = "/api/v1/inspection-templates/" + template;
        List<String> drafts = JsonPath.read(body(as(owner, get(path))), "$.data.versions[?(@.status == 'DRAFT')].id");
        as(owner, put(path + "/versions/" + drafts.getFirst()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("samplingType", "FIXED", "sampleSize", 1, "acceptanceNumber", 0,
                        "parameters", parameters)))).andExpect(status().isOk());
        as(owner, postJson(path + "/publish", Map.of("effectiveFrom", TODAY))).andExpect(status().isOk());
        return template;
    }

    /** A result no rule can judge is the reviewer's to decide, and the certificate says what they decided. */
    @Test
    void aResultJudgedOnReviewSaysHowItWasJudged() throws Exception {
        for (boolean accepted : new boolean[] {true, false}) {
            String batch = startBatch(product());
            consumeLot(batch, releasedLot("50").id(), "50").andExpect(status().isOk());
            complete(batch, "50").andExpect(status().isOk());
            String template = reviewerDecides();
            String path = "/api/v1/inspections/" + idOf(body(as(owner, postJson("/api/v1/inspections",
                    Map.of("productionBatchId", batch, "templateId", template))).andExpect(status().isCreated())));
            as(owner, postJson(path + "/execute", Map.of("results", List.of(
                    Map.of("parameterCode", "DIA", "sampleNumber", 1, "valueText", "Dull"))))).andExpect(status().isOk());
            as(owner, postJson(path + "/submit", Map.of())).andExpect(status().isOk());
            as(manager, postJson(path + "/approve", Map.of("result", accepted ? "PASS" : "FAIL")))
                    .andExpect(status().isOk());
            as(manager, postJson(path + "/disposition", Map.of("note", "Agreed",
                    "disposition", accepted ? "ACCEPT" : "CONDITIONAL_ACCEPTANCE"))).andExpect(status().isOk());
            String text = text(certificate(owner, "batchId=" + batch)).replaceAll("\\s+", " ");
            assertThat(text).contains("Dull", accepted ? "Accepted on review" : "Not accepted on review");
        }
    }

    /** The reviewer fails the inspection as a whole: that a measurement failed says nothing of the finish. */
    @Test
    void aResultWithNoRuleIsNotBlamedForAnothersFailure() throws Exception {
        String batch = startBatch(product());
        consumeLot(batch, releasedLot("50").id(), "50").andExpect(status().isOk());
        complete(batch, "50").andExpect(status().isOk());
        String template = reviewerDecides(List.of(Map.of("code", "DOSE", "name", "Dose", "dataType", "NUMERIC",
                "minValue", "0.9", "maxValue", "1.1", "criticality", "MAJOR", "mandatory", true,
                "perSample", true, "evidenceRequired", false)));
        String path = "/api/v1/inspections/" + idOf(body(as(owner, postJson("/api/v1/inspections",
                Map.of("productionBatchId", batch, "templateId", template))).andExpect(status().isCreated())));
        as(owner, postJson(path + "/execute", Map.of("results", List.of(
                Map.of("parameterCode", "DOSE", "sampleNumber", 1, "valueNumeric", "1.3"),
                Map.of("parameterCode", "DIA", "sampleNumber", 1, "valueText", "Dull"))))).andExpect(status().isOk());
        as(owner, postJson(path + "/submit", Map.of())).andExpect(status().isOk());
        as(manager, postJson(path + "/approve", Map.of("result", "FAIL"))).andExpect(status().isOk());
        as(manager, postJson(path + "/disposition", Map.of("note", "Agreed", "disposition", "CONDITIONAL_ACCEPTANCE")))
                .andExpect(status().isOk());
        String text = text(certificate(owner, "batchId=" + batch)).replaceAll("\\s+", " ");
        assertThat(text).contains("Does not conform", "No pass or fail rule").doesNotContain("Not accepted on review");
    }
}
