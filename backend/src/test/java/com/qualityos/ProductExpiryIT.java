package com.qualityos;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Finished batches expire, and expired goods are not shipped, moved or used. */
class ProductExpiryIT extends TraceabilityFixture {

    private String expiring(Integer days, boolean withContents) throws Exception {
        Map<String, Object> request = new java.util.HashMap<>(Map.of("code", code(), "name", "Syrup",
                "productType", "FINISHED", "uomId", unitId(owner, "PCS"), "expiresWithContents", withContents));
        request.put("shelfLifeDays", days);
        return idOf(body(as(owner, postJson("/api/v1/products", request)).andExpect(status().isCreated())));
    }

    private String made(String product) throws Exception {
        String batch = startBatch(product);
        consumeLot(batch, releasedLot("50").id(), "50").andExpect(status().isOk());
        complete(batch, "50").andExpect(status().isOk());
        inspectBatch(batch, "FQC", "20.0", "ACCEPT");
        return batch;
    }

    private void expire(String batch) {
        asDatabaseSuperuser().update("UPDATE production_batches SET expiry_date = ? WHERE id = ?::uuid",
                LocalDate.now().minusDays(2), batch);
    }

    private ResultActions view(String batch) throws Exception {
        return as(owner, get("/api/v1/production-batches/" + batch)).andExpect(status().isOk());
    }

    private ResultActions setExpiry(Session who, String batch, LocalDate date) throws Exception {
        return as(who, postJson("/api/v1/production-batches/" + batch + "/expiry",
                Map.of("expiryDate", date.toString(), "reason", "Stability result")));
    }

    private ResultActions use(String child, String parent) throws Exception {
        return as(owner, postJson("/api/v1/production-batches/" + child + "/consume",
                Map.of("parentBatchId", parent, "quantity", "1")));
    }

    private ResultActions send(String batch) throws Exception {
        return as(owner, postJson("/api/v1/stock-transfers", Map.of(
                "fromFacilityId", com.jayway.jsonpath.JsonPath.<String>read(body(view(batch)), "$.data.batch.facilityId"),
                "toFacilityId", facility(owner), "sentOn", TODAY,
                "items", List.of(Map.of("batchId", batch, "quantity", "5")))));
    }

    @Test
    void aBatchExpiresItsShelfLifeAfterItIsCompleted() throws Exception {
        LocalDate before = LocalDate.now();
        String batch = made(expiring(30, false));
        view(batch).andExpect(jsonPath("$.data.batch.expired").value(false))
                .andExpect(jsonPath("$.data.batch.expiryDate").value(org.hamcrest.Matchers.oneOf(
                        before.plusDays(30).toString(), LocalDate.now(java.time.ZoneId.of("Asia/Kolkata")).plusDays(30).toString())));
        view(made(product())).andExpect(jsonPath("$.data.batch.expiryDate").isEmpty());
    }

    @Test
    void expiredGoodsAreNotDispatchedUsedOrTransferred() throws Exception {
        String batch = made(expiring(30, false));
        expire(batch);
        view(batch).andExpect(jsonPath("$.data.batch.expired").value(true));
        dispatch(customer(), batch, "1", List.of()).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("expired on")));
        use(startBatch(product()), batch).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("expired on")));
        send(batch).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("expired on")));
    }

    @Test
    void goodsThatExpireWhileWaitingToShipDoNotLeave() throws Exception {
        String batch = made(expiring(30, false));
        String waiting = idOf(body(dispatch(customer(), batch, "1", List.of()).andExpect(status().isCreated())));
        expire(batch);
        ship(waiting).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.message").value(containsString("expired on")));
    }

    @Test
    void aRepackedProductExpiresNoLaterThanWhatItWasMadeFrom() throws Exception {
        String bulk = made(expiring(10, false));
        String date = com.jayway.jsonpath.JsonPath.read(body(view(bulk)), "$.data.batch.expiryDate");
        String packed = startBatch(expiring(300, true));
        use(packed, bulk).andExpect(status().isOk());
        complete(packed, "1").andExpect(status().isOk());
        view(packed).andExpect(jsonPath("$.data.batch.expiryDate").value(date));
        // Baked from it instead, it keeps its own shelf life.
        String baked = startBatch(expiring(300, false));
        use(baked, bulk).andExpect(status().isOk());
        complete(baked, "1").andExpect(status().isOk());
        view(baked).andExpect(jsonPath("$.data.batch.expiryDate").value(org.hamcrest.Matchers.not(date)));
    }

    @Test
    void anExpiryIsBroughtForwardAndNeverPutBack() throws Exception {
        String batch = made(product());
        LocalDate soon = LocalDate.now().plusDays(20);
        setExpiry(addMember(owner, "VIEWER"), batch, soon).andExpect(status().isForbidden());
        setExpiry(register(), batch, soon).andExpect(status().isNotFound());
        setExpiry(owner, batch, soon).andExpect(status().isOk());
        setExpiry(owner, batch, soon.plusDays(1)).andExpect(status().isUnprocessableContent());
        setExpiry(owner, batch, soon.minusDays(1)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.batch.expiryDate").value(soon.minusDays(1).toString()));
    }

    @Test
    void goodsSentToAnotherPlantKeepAndFollowTheirExpiry() throws Exception {
        String batch = made(expiring(30, false));
        String transfer = idOf(body(send(batch).andExpect(status().isCreated())));
        as(owner, postJson("/api/v1/stock-transfers/" + transfer + "/receive", Map.of("receivedOn", TODAY)))
                .andExpect(status().isOk());
        String there = asDatabaseSuperuser().queryForObject(
                "SELECT id::text FROM production_batches WHERE transferred_from_id = ?::uuid", String.class, batch);
        String date = com.jayway.jsonpath.JsonPath.read(body(view(batch)), "$.data.batch.expiryDate");
        view(there).andExpect(jsonPath("$.data.batch.expiryDate").value(date));
        LocalDate sooner = LocalDate.now().plusDays(5);
        setExpiry(owner, batch, sooner).andExpect(status().isOk());
        view(there).andExpect(jsonPath("$.data.batch.expiryDate").value(sooner.toString()));
    }
}
