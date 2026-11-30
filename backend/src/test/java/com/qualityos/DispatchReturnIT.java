package com.qualityos;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.web.servlet.ResultActions;

class DispatchReturnIT extends TraceabilityFixture {

    private String batch;
    private String dispatch;
    private String line;

    @BeforeEach
    void shipped() throws Exception {
        batch = releasedBatch(releasedLot("1000").id(), "1000", "1000");
        String response = body(dispatch(customer(), batch, "1000", List.of()).andExpect(status().isCreated()));
        dispatch = idOf(response);
        line = JsonPath.read(response, "$.data.lines[0].id");
        ship(dispatch).andExpect(status().isOk()).andExpect(jsonPath("$.data.shippedOn").value(TODAY));
    }

    private Map<String, Object> returnOf(String reference, String quantity, List<String> serials) {
        return Map.of("returnReference", reference, "reversalDate", TODAY, "reason", "Customer complaint",
                "items", List.of(Map.of("dispatchItemId", line, "quantity", quantity, "serialNumbers", serials)));
    }

    private ResultActions recordReturn(String reference, String quantity) throws Exception {
        return as(owner, postJson("/api/v1/dispatches/" + dispatch + "/reversals", returnOf(reference, quantity, List.of())));
    }

    private String returnItem(ResultActions result) throws Exception {
        return JsonPath.read(body(result.andExpect(status().isCreated())), "$.data.items[0].id");
    }

    /** Inspects returned goods: the owner measures, and the manager decides. */
    private String inspectReturn(String item, String value, String disposition) throws Exception {
        String inspection = idOf(body(inspect("returnItemId", item, "FQC").andExpect(status().isCreated())));
        String path = "/api/v1/inspections/" + inspection;
        as(owner, postJson(path + "/execute", Map.of("results", List.of(
                        Map.of("parameterCode", "DIA", "sampleNumber", 1, "valueNumeric", value)))))
                .andExpect(status().isOk());
        as(owner, postJson(path + "/submit", Map.of())).andExpect(status().isOk());
        as(manager, postJson(path + "/approve", Map.of())).andExpect(status().isOk());
        as(manager, postJson(path + "/disposition", Map.of("disposition", disposition))).andExpect(status().isOk());
        return inspection;
    }

    private void assertAvailable(String quantity) throws Exception {
        as(owner, get("/api/v1/production-batches/" + batch))
                .andExpect(jsonPath("$.data.batch.availableQuantity").value(quantity));
    }

    @Test
    void aReturnRecordedAsAQualityComplaintRaisesOneNcr() throws Exception {
        Map<String, Object> complaint = new HashMap<>(returnOf("RMA-Q", "30", List.of()));
        complaint.put("reason", "Shafts cracked in use");
        complaint.put("qualityComplaint", true);
        String body = body(as(owner, postJson("/api/v1/dispatches/" + dispatch + "/reversals", complaint))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.ncrNumber").isNotEmpty()));
        String ncr = JsonPath.read(body, "$.data.ncrId");
        String number = JsonPath.read(body, "$.data.reversalNumber");

        as(owner, get("/api/v1/ncrs/" + ncr))
                .andExpect(jsonPath("$.data.source").value("CUSTOMER_RETURN"))
                .andExpect(jsonPath("$.data.severity").value("MAJOR"))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.batchNumber").value(numberOf(batch)))
                .andExpect(jsonPath("$.data.dispatchReversalId").value(JsonPath.<String>read(body, "$.data.id")))
                .andExpect(jsonPath("$.data.title").value("Customer return " + number + " from Tata Motors"))
                .andExpect(jsonPath("$.data.description").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString(numberOf(batch) + " × 30"),
                        org.hamcrest.Matchers.containsString("Shafts cracked in use"))));
        as(owner, get("/api/v1/dispatch-reversals/" + JsonPath.read(body, "$.data.id")))
                .andExpect(jsonPath("$.data.ncrId").value(ncr));

        // A return that is not a complaint, such as the wrong size ordered, raises nothing.
        recordReturn("RMA-SIZE", "10").andExpect(status().isCreated()).andExpect(jsonPath("$.data.ncrId").isEmpty());
        as(owner, get("/api/v1/ncrs")).andExpect(jsonPath("$.data.totalItems").value(1));
    }

    private ResultActions complain(Session who, String dispatchId, String reference, String receivedOn)
            throws Exception {
        return as(who, postJson("/api/v1/dispatches/" + dispatchId + "/complaints", Map.of(
                "reference", reference, "receivedOn", receivedOn, "severity", "CRITICAL",
                "description", "Shafts snapped on the assembly line", "dispatchItemId", line)));
    }

    @Test
    void aComplaintWithNothingSentBackRaisesAnNcrOnTheDispatch() throws Exception {
        String body = body(complain(owner, dispatch, "CALL-17", TODAY).andExpect(status().isCreated()));
        String ncr = JsonPath.read(body, "$.data.id");
        as(owner, get("/api/v1/ncrs/" + ncr))
                .andExpect(jsonPath("$.data.source").value("CUSTOMER_COMPLAINT"))
                .andExpect(jsonPath("$.data.severity").value("CRITICAL"))
                .andExpect(jsonPath("$.data.dispatchId").value(dispatch))
                .andExpect(jsonPath("$.data.batchNumber").value(numberOf(batch)))
                .andExpect(jsonPath("$.data.title").value(org.hamcrest.Matchers.startsWith(
                        "Customer complaint from Tata Motors about DSP-")))
                .andExpect(jsonPath("$.data.description").value(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("reference CALL-17"),
                        org.hamcrest.Matchers.containsString(numberOf(batch) + " × 1000"),
                        org.hamcrest.Matchers.containsString("Shafts snapped on the assembly line"))));

        // A second complaint is its own NCR; nothing came back, so stock and returns are untouched.
        complain(owner, dispatch, "CALL-18", TODAY).andExpect(status().isCreated());
        as(owner, get("/api/v1/dispatches/" + dispatch + "/complaints"))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].id").value(ncr));
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversals")).andExpect(jsonPath("$.data.length()").value(0));
        assertAvailable("0.000000");

        // Not before the shipment, nor dated in the future.
        complain(owner, dispatch, "CALL-19", java.time.LocalDate.parse(TODAY).plusDays(1).toString())
                .andExpect(status().isUnprocessableContent());
        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        String unshipped = idOf(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())));
        as(owner, postJson("/api/v1/dispatches/" + unshipped + "/complaints", Map.of(
                "reference", "CALL-20", "receivedOn", TODAY, "severity", "MINOR", "description", "Late")))
                .andExpect(status().isUnprocessableContent());

        // Raising an NCR takes that right; another organisation sees nothing.
        complain(addMember(owner, "VIEWER"), dispatch, "CALL-21", TODAY).andExpect(status().isForbidden());
        Session stranger = register();
        complain(stranger, dispatch, "CALL-22", TODAY).andExpect(status().isNotFound());
        as(stranger, get("/api/v1/dispatches/" + dispatch + "/complaints")).andExpect(status().isNotFound());
    }

    @Test
    void aPartialReturnLeavesTheRestShippedAndStaysOutOfStock() throws Exception {
        recordReturn("RMA-1", "200")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("RETURN_RECEIVED"))
                .andExpect(jsonPath("$.data.dispatchNumber").isNotEmpty());

        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.status").value("PARTIALLY_REVERSED"))
                .andExpect(jsonPath("$.data.reversedQuantity").value("200.000000"))
                .andExpect(jsonPath("$.data.remainingQuantity").value("800.000000"))
                .andExpect(jsonPath("$.data.pendingQuantity").value("200.000000"));
        assertAvailable("0.000000");
        as(owner, get("/api/v1/dispatches"))
                .andExpect(jsonPath("$.data.items[0].lines[0].quantity").value("1000.000000"))
                .andExpect(jsonPath("$.data.items[0].lines[0].returnedQuantity").value("200.000000"));
    }

    @Test
    void acceptedGoodsReturnToStockOnlyAfterInspection() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        assertAvailable("0.000000");
        inspectReturn(item, "20.0", "ACCEPT");
        assertAvailable("200.000000");
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversals"))
                .andExpect(jsonPath("$.data[0].status").value("CLOSED"))
                .andExpect(jsonPath("$.data[0].items[0].status").value("ACCEPTED"));
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.acceptedQuantity").value("200.000000"));
    }

    @Test
    void rejectedGoodsNeverReturnToStockAndRaiseAnNcr() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        String inspection = inspectReturn(item, "25", "REJECT");
        assertAvailable("0.000000");
        as(owner, get("/api/v1/ncrs").param("inspectionId", inspection))
                .andExpect(jsonPath("$.data.totalItems").value(1));
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.rejectedQuantity").value("200.000000"));

        // The batch keeps its status: a failed return does not reach goods that were never returned.
        as(owner, get("/api/v1/production-batches/" + batch))
                .andExpect(jsonPath("$.data.batch.status").value("RELEASED"));
    }

    @Test
    void cancellingAnInspectionPutsTheGoodsBackInTheQueue() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        String inspection = idOf(body(inspect("returnItemId", item, "FQC").andExpect(status().isCreated())));
        inspect("returnItemId", item, "FQC").andExpect(status().isUnprocessableContent());
        as(owner, postJson("/api/v1/inspections/" + inspection + "/cancel", Map.of("reason", "Started too early"))).andExpect(status().isOk());
        inspect("returnItemId", item, "FQC").andExpect(status().isCreated());
    }

    @Test
    void returnedGoodsTakeOnlyAFinalOrOutgoingTemplate() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        inspect("returnItemId", item, "IPQC").andExpect(status().isUnprocessableContent());
        inspect("returnItemId", item, "OQC").andExpect(status().isCreated());
    }

    @Test
    void severalPartialReturnsAddUpToAFullReversal() throws Exception {
        recordReturn("RMA-1", "200").andExpect(status().isCreated());
        recordReturn("RMA-2", "300").andExpect(status().isCreated());
        recordReturn("RMA-3", "501").andExpect(status().isUnprocessableContent());
        recordReturn("RMA-3", "500").andExpect(status().isCreated());
        recordReturn("RMA-4", "1").andExpect(status().isUnprocessableContent());

        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.status").value("FULLY_REVERSED"))
                .andExpect(jsonPath("$.data.remainingQuantity").value("0.000000"));
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversals"))
                .andExpect(jsonPath("$.data.length()").value(3));
    }

    @Test
    void theSameReturnSentTwiceIsRefused() throws Exception {
        recordReturn("RMA-1", "200").andExpect(status().isCreated());
        recordReturn("RMA-1", "200").andExpect(status().isConflict());
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.reversedQuantity").value("200.000000"));
    }

    @Test
    void aReturnFollowsItsSerialNumbers() throws Exception {
        String serialBatch = startBatch(product());
        consumeLot(serialBatch, releasedLot("3").id(), "2").andExpect(status().isOk());
        complete(serialBatch, "2").andExpect(status().isOk());
        String first = "S-" + code();
        String second = "S-" + code();
        as(owner, postJson("/api/v1/production-batches/" + serialBatch + "/serials",
                        Map.of("serialNumbers", List.of(first, second))))
                .andExpect(status().isOk());
        inspectBatch(serialBatch, "FQC", "20.0", "ACCEPT");
        String response = body(dispatch(customer(), serialBatch, "2", List.of(first, second)));
        dispatch = idOf(response);
        line = JsonPath.read(response, "$.data.lines[0].id");
        ship(dispatch).andExpect(status().isOk());
        String path = "/api/v1/dispatches/" + dispatch + "/reversals";

        as(owner, postJson(path, returnOf("A", "1", List.of("UNKNOWN")))).andExpect(status().isUnprocessableContent());
        as(owner, postJson(path, returnOf("A", "2", List.of(first)))).andExpect(status().isUnprocessableContent());
        String item = returnItem(as(owner, postJson(path, returnOf("A", "1", List.of(first)))));
        as(owner, postJson(path, returnOf("B", "1", List.of(first)))).andExpect(status().isUnprocessableContent());

        batch = serialBatch;
        inspectReturn(item, "20.0", "ACCEPT");
        // It is on hand again, but its customer knew it by that number.
        as(owner, postJson("/api/v1/material-corrections", Map.of("productionBatchId", serialBatch,
                "serialNumbers", List.of(first), "reason", "Typed wrong")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(
                        org.hamcrest.Matchers.containsString("has come back from a customer")));
        dispatch(customer(), serialBatch, "1", List.of(first)).andExpect(status().isCreated());
    }

    @Test
    void returnsShowOnTheTraceAndTheCustomerStaysOnIt() throws Exception {
        recordReturn("RMA-1", "1000").andExpect(status().isCreated());
        as(owner, get("/api/v1/traceability/batches/" + numberOf(batch)))
                .andExpect(jsonPath("$.data.returns[0].returnReference").value("RMA-1"))
                .andExpect(jsonPath("$.data.affectedCustomers[0]").value("Tata Motors"))
                .andExpect(jsonPath("$.data.timeline[*].kind", hasItem("RETURNED")));
    }

    @Test
    void aShippedDispatchCannotBeReversedAndStockStaysOut() throws Exception {
        as(owner, postJson("/api/v1/dispatches/" + dispatch + "/reverse", Map.of("reason", "Mistake")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(
                        "These goods physically shipped. Record a customer return instead."));
        assertAvailable("0.000000");
    }

    @Test
    void aDispatchWithAReturnCannotBeReversed() throws Exception {
        recordReturn("RMA-1", "1").andExpect(status().isCreated());
        as(owner, postJson("/api/v1/dispatches/" + dispatch + "/reverse", Map.of("reason", "Mistake")))
                .andExpect(status().isUnprocessableContent());
        assertAvailable("0.000000");
    }

    @Test
    void anUnshippedDispatchCanBeCancelledAndThenNeitherShipsNorReturns() throws Exception {
        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        String voided = idOf(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())));
        dispatch = voided;
        recordReturn("RMA-2", "1").andExpect(status().isUnprocessableContent());

        as(owner, postJson("/api/v1/dispatches/" + voided + "/reverse", Map.of("reason", "Mistake")))
                .andExpect(status().isOk());
        ship(voided).andExpect(status().isUnprocessableContent());
        recordReturn("RMA-2", "1").andExpect(status().isUnprocessableContent());
    }

    @Test
    void aShipmentIsConfirmedOnceOnAPlausibleDate() throws Exception {
        ship(dispatch).andExpect(status().isConflict());

        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        String pending = idOf(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())));
        for (LocalDate date : List.of(LocalDate.now().plusDays(2), LocalDate.now().minusDays(2))) {
            as(owner, postJson("/api/v1/dispatches/" + pending + "/shipment", Map.of("shippedOn", date.toString())))
                    .andExpect(status().isUnprocessableContent());
        }
    }

    @Test
    void theDatabaseEnforcesTheShippingRules() throws Exception {
        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        String pending = idOf(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())));
        String tenant = owner.tenantId().toString();
        List<String> statements = List.of(
                "INSERT INTO trace_corrections (id, tenant_id, dispatch_id, reason) VALUES ('%s', '%s', '%s', 'x')"
                        .formatted(UUID.randomUUID(), tenant, dispatch),
                ("INSERT INTO dispatch_reversals (id, tenant_id, reversal_number, dispatch_id, return_reference, "
                        + "reversal_date, reason) VALUES ('%s', '%s', 'R', '%s', 'R', now(), 'x')")
                        .formatted(UUID.randomUUID(), tenant, pending),
                "UPDATE dispatch_shipments SET shipped_on = now()",
                "DELETE FROM dispatch_shipments");
        for (String sql : statements) {
            assertThatThrownBy(() -> asAppRole(owner.tenantId(), statement -> statement.update(sql)))
                    .as(sql).isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void heldGoodsStayOutOfStock() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        inspectReturn(item, "25", "HOLD");
        assertAvailable("0.000000");
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversals"))
                .andExpect(jsonPath("$.data[0].status").value("PENDING_INSPECTION"))
                .andExpect(jsonPath("$.data[0].items[0].disposition").value("HOLD"));
    }

    @Test
    void aRecallStillReachesACustomerWhoReturnedEverythingAndTheNextCustomerToo() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "1000"));
        inspectReturn(item, "20.0", "ACCEPT");
        assertAvailable("1000.000000");

        String second = idOfCustomer("Bajaj Auto");
        dispatch(second, batch, "400", List.of()).andExpect(status().isCreated());

        as(owner, get("/api/v1/traceability/batches/" + numberOf(batch)))
                .andExpect(jsonPath("$.data.affectedCustomers", containsInAnyOrder("Tata Motors", "Bajaj Auto")))
                .andExpect(jsonPath("$.data.dispatches.length()").value(2))
                .andExpect(jsonPath("$.data.returns[0].items[0].status").value("ACCEPTED"));
        as(owner, get("/api/v1/dispatches/" + dispatch + "/reversal-summary"))
                .andExpect(jsonPath("$.data.status").value("FULLY_REVERSED"))
                .andExpect(jsonPath("$.data.dispatchedQuantity").value("1000.000000"));
    }

    @Test
    void anotherTenantAndViewersCannotConfirmAShipment() throws Exception {
        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        String pending = idOf(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())));
        String path = "/api/v1/dispatches/" + pending + "/shipment";
        as(addMember(owner, "VIEWER"), postJson(path, Map.of("shippedOn", TODAY))).andExpect(status().isForbidden());
        as(register(), postJson(path, Map.of("shippedOn", TODAY))).andExpect(status().isNotFound());
    }

    private String idOfCustomer(String name) throws Exception {
        return idOf(body(as(owner, postJson("/api/v1/customers", Map.of("code", code(), "name", name)))
                .andExpect(status().isCreated())));
    }

    @Test
    void aReturnDateMustBeBetweenDispatchAndToday() throws Exception {
        for (LocalDate date : List.of(LocalDate.now().plusDays(2), LocalDate.now().minusDays(2))) {
            Map<String, Object> request = new HashMap<>(returnOf("RMA-1", "1", List.of()));
            request.put("reversalDate", date.toString());
            as(owner, postJson("/api/v1/dispatches/" + dispatch + "/reversals", request))
                    .andExpect(status().isUnprocessableContent());
        }
    }

    @Test
    void aLineFromAnotherDispatchIsRefused() throws Exception {
        String other = releasedBatch(releasedLot("5").id(), "5", "5");
        line = JsonPath.read(body(dispatch(customer(), other, "1", List.of()).andExpect(status().isCreated())),
                "$.data.lines[0].id");
        recordReturn("RMA-1", "1").andExpect(status().isUnprocessableContent());
    }

    @Test
    void anotherTenantAndViewersCannotReachReturns() throws Exception {
        String id = idOf(body(recordReturn("RMA-1", "1").andExpect(status().isCreated())));
        Session viewer = addMember(owner, "VIEWER");
        as(viewer, postJson("/api/v1/dispatches/" + dispatch + "/reversals", returnOf("RMA-2", "1", List.of())))
                .andExpect(status().isForbidden());

        Session stranger = register();
        as(stranger, get("/api/v1/dispatch-reversals/" + id)).andExpect(status().isNotFound());
        as(stranger, get("/api/v1/dispatch-reversals")).andExpect(jsonPath("$.data.totalItems").value(0));
        as(stranger, get("/api/v1/dispatches/" + dispatch + "/reversals")).andExpect(status().isNotFound());
        as(stranger, get("/api/v1/dispatches/" + dispatch + "/reversal-summary")).andExpect(status().isNotFound());
        as(stranger, postJson("/api/v1/dispatches/" + dispatch + "/reversals", returnOf("RMA-3", "1", List.of())))
                .andExpect(status().isNotFound());
    }

    @Test
    void returnsAndDispatchesCannotBeDeletedOrAltered() throws Exception {
        String item = returnItem(recordReturn("RMA-1", "200"));
        inspectReturn(item, "20.0", "ACCEPT");

        List<String> statements = new ArrayList<>(List.of(
                "DELETE FROM dispatch_reversal_items",
                "DELETE FROM dispatch_reversals",
                "DELETE FROM dispatch_records",
                "UPDATE dispatch_reversal_items SET quantity = 1",
                "UPDATE dispatch_reversals SET reason = 'Rewritten'"));
        for (String sql : statements) {
            assertThatThrownBy(() -> asAppRole(owner.tenantId(), statement -> statement.update(sql)))
                    .as(sql).isInstanceOf(DataAccessException.class);
        }
    }
}
