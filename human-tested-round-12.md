# Human testing report, round 12: QualityOS

**Date:** 30 Nov 2026
**Build:** Docker images built from `dev` at 994a2af (PR #193, migration V81). The backend image was rebuilt with the H1 and H2 fixes from the working tree after they were found. Recall RCL-2 and stages 20 to 26 ran on the rebuilt image; everything before ran on 994a2af.
**How it was tested:** In headless Chromium, through the UI, by scripted flows. Each user had their own browser profile and login. The database was used only to check the migration.

**What this round is for:** recall closure and its approval (PR #192 and #193), which had no browser test since #193. The company is new (Sahyadri Herbals, Ayurvedic powders), but the products, recipe, plan and quality gates follow round 11's shape. It is a regression run outside the recall, not new coverage.

---

## 1. Summary

| | |
|---|---|
| Result | 2 defects, both in recall closure, both fixed and re-tested in the browser |
| Passed | Every stage from signup to conversions after use, apart from H1 and H2 |
| Users | 23 in 11 roles |
| Accessibility | axe on 8 pages, no violations |
| Not covered | Rework orders, offline inspections, payments, serial-tracked products, single-plant users approving a recall |

## 2. Issues

### H1 (high, fixed): goods sent to a customer after the closure request could be hidden by a return

- **What happened:** closure of RCL-1 was requested and accepted 1556 PCS still with customers. Then 30 PCS came back from Deccan Ayur Stores, and 30 recalled PCS went to Godavari Pharmacy by override. The total was still 1556, so the second QM's approval closed the recall. Nobody had confirmed the new shipment.
- **Cause:** PR #193 compared what was accepted by unit, as one total. A settled customer is not reopened by a new dispatch, so nothing else stopped it.
- **Fix:** what is accepted is recorded by dispatch, and any dispatch with more out than was accepted refuses approval.

### H2 (high, fixed): returned goods and goods in transit were not counted, and became sellable after closure

- **What happened:** RCL-1 closed while 30 returned PCS awaited inspection. They were then inspected and accepted, and PB-2 went from 94 to 124 PCS for sale.
- **Cause:** such goods are neither with a customer nor in stock, so the closure review saw neither. A transfer in transit has the same gap (found in the code, then confirmed by a test).
- **Fix:** closure and approval are refused while a return of a recalled batch is undecided or a transfer of it is not received. The message names each, such as "RET-2026-00004 (PB-2026-00002): 30 PCS". There is no box to tick past it.

### Observations

- **O10: goods returned after the recall closes can be accepted into stock** by an ordinary inspection, with no mention of the recall. Goods accepted as staying with customers can still come back. Needs a product decision.
- **O11: closure waits for returns that are only expected.** If the goods never arrive, someone must cancel the return first. This is a consequence of the H2 fix.
- **Requests made before the H1 fix** hold confirmations by unit. If goods are still with customers, approval asks for them to be sent back and made again.
- **Still open from earlier rounds:** O4 (product conversions only on BOM lines), O5 (FFS-01 has an open breakdown and is listed as available), O6 to O9.

## 3. Test data

Sahyadri Herbals, GSTIN 27AAQCS4471M1ZK. Plants NSK-1 Nashik and HBL-1 Hubballi, depot HYD-1 Hyderabad. Products TRIBULK (recipe, KG) and TRI100 (BOM, PCS). Passwords are those of the test harness; mail is caught by Mailpit.

RCL-1 (on PB-1) was closed through H1, so it stays closed. RCL-2 (on PB-2) is the re-test.

## 4. Recall scenarios

| Scenario | Result |
|---|---|
| Dispatch of a recalled batch, and of one transferred to Hyderabad | Refused, naming the recall |
| Request with unresolved customers, or with stock on hand | Refused, naming each customer and batch |
| Requester approves their own request | Not offered |
| Stock grows after the request (30 returned and accepted) | Approval refused. The message was not captured in this run. |
| Goods with customers grow after the request (override dispatch of 10) | Approval refused. The message was not captured in this run. |
| 30 back from one customer, 30 out to another | **Closed (H1).** After the fix: "Goods remain with customers… Send the request back so it can be." |
| Transfer of 20 in transit | After the H2 fix: refused, "STR-2026-00002 (PB-2026-00002): 20 PCS" |
| Return awaiting inspection | **Closed, then sellable (H2).** After the fix: refused, at request and at approval |
| Part of the stock rejected | Refused, naming only the batches left |
| All stock rejected at both plants | Closed by the second QM. None of the rejected batches is offered for dispatch. |

## 5. Other workflows

All passed: signup and invitations, facilities and shifts, suppliers, units and conversions, purchasing and receiving (over-receipt, expired lot and fractions refused), IQC with AQL, recipe, BOM and routing, production plan, work orders, quality gates, dispatch and returns, transfer, traceability, calibration, downtime, NCR to CAPA, process audit, 12 reports, analytics, and conversions after use. Pages opened by URL as six roles showed no unexpected access.

Work order WO-2026-00004 could not be released because TRI500 has no approved recipe. That is the rule, and the flow expects it.

## 6. Fix status

The fixes are in the working tree, not committed.

| ID | Where | Tests |
|---|---|---|
| H1 | `RecallService.outstandingByDispatch` | `RecallIT.goodsReturnedByOneCustomerDoNotHideGoodsSentToAnother` |
| H2 | `TraceabilityService.undecided`, `RecallService.review` | `RecallIT.aReturnNotYetDecidedStopsClosure`, `aTransferNotYetReceivedStopsClosureAndApproval` |

With both fixes taken out, exactly these three tests fail. Two older tests closed a recall with an undecided return; they now reject the return first.

Backend: `mvn verify`, 209 unit and 815 integration tests. The frontend was not changed, and its tests were not run.

## After round 12: safety gaps from the multi-industry review (30 Nov 2026)

Built on branch `feat/industry-safety`, and checked in the browser on this round's organisation.

| Gap | What changed | Checked in the browser |
|---|---|---|
| Finished batches had no expiry date | A product has a shelf life. A batch gets its expiry when completed, transfers keep it, and expired goods are refused at dispatch, shipment, use and transfer. A repacked product expires no later than its contents. An expiry can be brought forward with a reason, never extended. | TRI500 given 365 days. PB-2026-00001 set to 20 Dec; moving it to 20 Jan was refused; brought forward to 29 Nov it read "Expired on" and was not offered for dispatch. |
| Goods returned after a recall closed went back on sale (O10) | For goods that left before the recall closed, accepting them needs recall permission and a reason. The same permission is needed to reverse an unshipped dispatch. | Plant manager refused. Quality manager refused without a reason, then accepted with one; the audit log has it. |
| An open breakdown entered by hand left the machine available (O5) | The stop takes the machine down and ending it puts it back. Setting the machine back by hand ends the stop. | PUL-01: available, breakdown, available. |
| **Found while testing:** a breakdown could not be recorded while any maintenance was planned for later | An open stop now counts as lasting until now, not forever. | Integration test only. |

**Limits**
- Batches made before a product had a shelf life have no expiry until someone sets one.
- A breakdown already open before this change (FFS-01) does not move its machine until the stop is edited or the machine is set by hand.
- A shipment is checked against its shipping date, so that a real past shipment can still be recorded.
- Scripts only; not tried by a factory user.

## Item 2: serials, packs, yield and certificates (30 Nov 2026)

Built on branch `feat/multi-industry` (migration V83). Checked in the browser with a new product, a dosing pump, on this round's organisation.

| Change | Checked in the browser |
|---|---|
| Serial numbers by product: as the organisation's setting, always or never. Always needs a product counted in pieces. | KG refused, PCS saved. Dispatch and transfer without numbers refused. |
| **Bug fixed:** a transfer left its serial numbers behind, so the receiving plant's goods shipped untraced and the sender could ship units it no longer had. Serials now move with the goods. | Unit in transit and unit moved both refused at the source, and shipped from the depot. |
| **Bug fixed:** serialised goods could be returned without saying which units. | Refused without numbers, accepted with five. |
| Packs (O4): work orders, plan lines, batch start and completion, dispatch, transfer and return take any unit the item converts from | Batch started and completed as 2 cartons, transfer, dispatch, return and work order in cartons. Shown as "5 PCS (1 CTN5)". |
| Expected yield by product; outside it a reason is needed. Within it, material issued for the whole order needs no variance reason (D18). | Batch completed at 80% of plan refused without a reason. |
| Certificate of analysis, for a batch or a dispatch. None for a batch held, rejected, recalled or without an accepted final inspection. | Both downloaded and read. The first version printed empty labels; fixed and downloaded again. |

Tests: `mvn verify` 209 unit and 841 integration; frontend 237. Each of 30 rules broken on purpose failed at least one test.

**Integration test only:** the yield reason and D18 on a work order, product serial rules on a work order, a cancelled transfer giving its serials back, conditional acceptance, and refused certificates. A quantity converted on a production plan line has no test.

**Limits**
- Serialised units used as components of another product are not tracked by serial.
- Units sent between plants before this change stay listed at the sender. The goods that arrived have no serial numbers until they are added.
- The finished-goods receipt and the shop floor stay in the product's own unit. A plan line and a batch do not keep what was typed.
- The certificate shows one batch at a time and carries no electronic signature. Suppliers' certificates are still attached files.
- Scripts only; not tried by a factory user.
