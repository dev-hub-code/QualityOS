package com.qualityos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.qualityos.traceability.entity.FinishedProduct;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Units move in one statement, however many there are: one at a time took a minute for 5,000 of them. */
class SerialMovesIT extends TraceabilityFixture {

    @Autowired
    private EntityManagerFactory factory;

    private Statistics statistics;
    private List<String> serials;
    private String batch;

    @BeforeEach
    void units() throws Exception {
        String prefix = code();
        serials = IntStream.range(0, 60).mapToObj(n -> prefix + "-" + n).toList();
        batch = startBatch(product());
        consumeLot(batch, releasedLot("5").id(), "3").andExpect(status().isOk());
        complete(batch, "60").andExpect(status().isOk());
        as(owner, postJson("/api/v1/production-batches/" + batch + "/serials", Map.of("serialNumbers", serials)))
                .andExpect(status().isOk());
        inspectBatch(batch, "FQC", "20.0", "ACCEPT");
        statistics = factory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    @AfterEach
    void noneWereUpdatedOneByOne() {
        long updates = statistics.getEntityStatistics(FinishedProduct.class.getName()).getUpdateCount();
        statistics.setStatisticsEnabled(false);
        assertThat(updates).isZero();
    }

    private int count(String where) {
        return asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM finished_products WHERE tenant_id = ?"
                + " AND updated_by = ? AND " + where, Integer.class, owner.tenantId(), owner.userId());
    }

    @Test
    void aDispatchAndItsReversalMoveEveryUnitAndNoOther() throws Exception {
        String sent = JsonPath.read(body(dispatch(customer(), batch, "40", serials.subList(0, 40))
                .andExpect(status().isCreated())), "$.data.id");
        assertThat(count("dispatch_item_id IS NOT NULL AND version = 1")).isEqualTo(40);
        String other = JsonPath.read(body(dispatch(customer(), batch, "5", serials.subList(40, 45))
                .andExpect(status().isCreated())), "$.data.id");
        assertThat(other).isNotEqualTo(sent);
        as(owner, postJson("/api/v1/dispatches/" + sent + "/reverse", Map.of("reason", "Entered twice")))
                .andExpect(status().isOk());
        assertThat(count("dispatch_item_id IS NULL AND version = 2")).isEqualTo(40);
        assertThat(count("dispatch_item_id IS NOT NULL")).isEqualTo(5);
        dispatch(customer(), batch, "40", serials.subList(0, 40)).andExpect(status().isCreated());
    }

    @Test
    void theSameUnitOnTwoLinesIsRefusedAndNothingMoves() throws Exception {
        Map<String, Object> line = Map.of("productionBatchId", batch, "quantity", "2", "serialNumbers",
                serials.subList(0, 2));
        as(owner, postJson("/api/v1/dispatches", Map.of("customerId", customer(), "dispatchedOn", TODAY, "items",
                List.of(line, line)))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("already shipped")));
        assertThat(count("dispatch_item_id IS NOT NULL")).isZero();
    }

    private String transfer(List<String> moved) throws Exception {
        return JsonPath.read(body(as(owner, postJson("/api/v1/stock-transfers", Map.of(
                "fromFacilityId", from(), "toFacilityId", to(), "sentOn", TODAY, "items", List.of(Map.of(
                        "batchId", batch, "quantity", String.valueOf(moved.size()), "serialNumbers", moved)))))
                .andExpect(status().isCreated())), "$.data.id");
    }

    private String from() throws Exception {
        return asDatabaseSuperuser().queryForObject("SELECT facility_id::text FROM production_batches WHERE id = ?::uuid",
                String.class, batch);
    }

    private String to() throws Exception {
        return facility(owner);
    }

    @Test
    void aTransferMovesItsUnitsAndReceivingPutsThemInTheBatchThatArrived() throws Exception {
        String sent = transfer(serials.subList(0, 30));
        assertThat(count("transfer_item_id IS NOT NULL")).isEqualTo(30);
        dispatch(customer(), batch, "1", serials.subList(0, 1)).andExpect(status().isUnprocessableContent());
        as(owner, postJson("/api/v1/stock-transfers/" + sent + "/receive", Map.of("receivedOn", TODAY)))
                .andExpect(status().isOk());
        assertThat(count("transfer_item_id IS NULL AND production_batch_id <> '" + batch + "'")).isEqualTo(30);
        assertThat(count("production_batch_id = '" + batch + "' AND version > 0")).isZero();
    }

    @Test
    void aCancelledTransferPutsItsUnitsBack() throws Exception {
        String sent = transfer(serials.subList(0, 30));
        String other = transfer(serials.subList(30, 35));
        as(owner, postJson("/api/v1/stock-transfers/" + sent + "/cancel", Map.of("reason", "Not needed")))
                .andExpect(status().isOk());
        assertThat(other).isNotEqualTo(sent);
        assertThat(count("transfer_item_id IS NOT NULL")).isEqualTo(5);
        dispatch(customer(), batch, "30", serials.subList(0, 30)).andExpect(status().isCreated());
    }

    @Test
    void acceptedReturnsPutOnlyTheirOwnUnitsBack() throws Exception {
        String sent = body(dispatch(customer(), batch, "10", serials.subList(0, 10)).andExpect(status().isCreated()));
        ship(idOf(sent)).andExpect(status().isOk());
        as(owner, postJson("/api/v1/dispatches/" + idOf(sent) + "/reversals", Map.of("reversalDate", TODAY,
                "reason", "Wrong size", "returnReference", "RMA-1", "items", List.of(Map.of("dispatchItemId",
                        JsonPath.read(sent, "$.data.lines[0].id"), "quantity", "4", "serialNumbers",
                        serials.subList(0, 4)))))).andExpect(status().isCreated());
        String item = asDatabaseSuperuser().queryForObject("SELECT id::text FROM dispatch_reversal_items WHERE"
                + " tenant_id = ?", String.class, owner.tenantId());
        String inspection = "/api/v1/inspections/" + idOf(body(inspect("returnItemId", item, "FQC")
                .andExpect(status().isCreated())));
        as(owner, postJson(inspection + "/execute", Map.of("results", List.of(
                Map.of("parameterCode", "DIA", "sampleNumber", 1, "valueNumeric", "20.0"))))).andExpect(status().isOk());
        as(owner, postJson(inspection + "/submit", Map.of())).andExpect(status().isOk());
        as(manager, postJson(inspection + "/approve", Map.of())).andExpect(status().isOk());
        as(manager, postJson(inspection + "/disposition", Map.of("disposition", "ACCEPT"))).andExpect(status().isOk());
        // The manager decided, so it is the manager who moved them.
        assertThat(asDatabaseSuperuser().queryForObject("SELECT count(*)::int FROM finished_products WHERE tenant_id = ?"
                + " AND updated_by = ? AND dispatch_item_id IS NULL AND version = 2", Integer.class, owner.tenantId(),
                manager.userId())).isEqualTo(4);
        assertThat(count("dispatch_item_id IS NOT NULL")).isEqualTo(6);
        dispatch(customer(), batch, "4", serials.subList(0, 4)).andExpect(status().isCreated());
    }
}
