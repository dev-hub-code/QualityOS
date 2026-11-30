# Human testing report, round 11: QualityOS

**Date:** 29 Nov 2026
**Build:** Docker images built from `dev` at 9e7fa7d. This includes the round 10 O2 and O3 fixes (PR #191). After H1 was found, the images were rebuilt with the H1 fix from the working tree.
**How it was tested:** In a real Chromium browser, through the UI, the way people use it. Each user had their own browser profile and login. Each step was done by the role that does it in a real plant. The API and database were used only to read back what was stored.

**What is new in this round:**
- **A hybrid food maker:** Narmada Agro Foods, which blends and packs garam masala.
  - Plants: Vadodara in Gujarat, where spices are roasted and blended, and Indore in Madhya Pradesh, where the blend is packed.
  - A depot at Kolkata in West Bengal.
- **Process and discrete production in one organisation:**
  - The blend (GMBLEND, KG) is a process product with a recipe. Its salt line is entered as **0.3 BAG** and its cardamom line as **GM**.
  - The 100 g pouch (GM100, PCS) is a discrete product with a BOM. Its blend line is "100 GM (0.1 KG)".
- **Production plans, for the first time:**
  - The planner builds the plan and the production manager approves it.
  - Work orders are raised from the plan's lines.
- **Quality gates:** a checkpoint after roasting blocks the next operation until its inspection passes. A final-release checkpoint blocks dispatch.
- **Food rules:**
  - Lots are issued expiry-first.
  - An expired lot is refused at receipt.
  - An AQL sampling plan is used for black pepper.
- **A Class I food recall** reported to FSSAI, which reaches the pouches built from the blend, including pouches transferred to Kolkata.

---

## 1. Summary

| | |
|---|---|
| Workflows tested | <ul><li>Signup and invitations</li><li>Facilities, departments, shifts and holidays</li><li>Master data and supplier approval</li><li>Units and item conversions</li><li>Purchasing and receiving, with expiry</li><li>Templates, IQC and AQL sampling</li><li>**Recipes and BOMs in one organisation**</li><li>**Production plans**</li><li>Work orders and expiry-first issue</li><li>**Quality gates on the shop floor and at dispatch**</li><li>IPQC, FQC, OQC and close short</li><li>Dispatch, returns and return inspection</li><li>Stock transfer and traceability</li><li>**Recall with acknowledgement, exceptions and closure**</li><li>Calibration and downtime</li><li>NCR to CAPA</li><li>Process audit</li><li>Reports and analytics</li><li>Billing</li><li>Conversions after use</li></ul> |
| Not repeated this round | Rework orders, which round 10 covered. |
| Users | 23: an owner, then 2 per role (11 roles) |
| Pages opened by URL | Each restricted page, as a Viewer, an Auditor, an Operator, an Inspector, a Supplier Manager and a Planner |
| Accessibility | axe (WCAG 2.1 AA) on 8 pages, all clean: <ul><li>Return</li><li>Production plan</li><li>Quality checkpoints</li><li>Recipe</li><li>Work order</li><li>Recall</li><li>Inspection</li><li>Units</li></ul> |
| Issues found | **1 (H1, high).** It is fixed and re-tested in the browser. |
| Observations | 4 new (O6 to O9), plus O4 and O5 carried from round 10. None blocks work. |
| Restarts | None. After the H1 fix, testing went on with the same organisation. |

---

## 2. Issues

### H1 (high, fixed): A closed recall freed recalled stock still in our own plants for sale

- **What happened:**
  - RCL-1 recalled blend batch PB-1. Its scope included the pouch batch PB-2 built from it, and PB-2-T1 at Kolkata.
  - While the recall was open, dispatching PB-2-T1 was correctly refused: "Batch PB-2026-00002-T1 is under recall RCL-2026-00001".
  - The closure review asked only about customers: each had to be resolved or given an exception, and goods left with them had to be accepted.
  - After RCL-1 closed, 10 pouches of PB-2-T1 were dispatched to Deccan Grocers without any warning (DSP-3).
  - At that point the organisation still held 104 PCS of PB-2 at Vadodara, 190 PCS of PB-2-T1 at Kolkata and 8 KG of the PB-1 blend. All of it was free to sell.
- **Why it matters:** a food recall that ends with the suspect stock back on sale defeats the recall. Nothing on the closure review showed that stock was still on hand.
- **Fix:**
  - The closure review now lists **"Still in your plants"**, meaning each recalled batch that is not rejected and still has stock available. For example: "PB-2026-00002 (GM100): 104 PCS, PB-2026-00002-T1 (GM100): 190 PCS".
  - Closure is refused while any is listed, unless that stock is dealt with. The message: "Recalled stock is still in your plants, and nothing stops it being dispatched once the recall closes: … Reject it, such as with an outgoing inspection, or confirm it is cleared for sale and say why in the note."
  - When stock is on hand, the closure request offers a second box: "I confirm the recalled stock still on hand is cleared for sale, as explained in the note". This covers stock that was retested and cleared.
  - **Correction, 30 Nov:** this report first said the check is made again when a second person approves. It was not: approval took the stock and the goods with customers as confirmed. A repository review found this, and PR #193 fixed it.

### Observations

- **O6: An ad-hoc inspection of a batch does not satisfy the batch's pending gate, and the batch page gives no hint.**
  - INS-8 and INS-9 were in-process inspections of the blend batch, started from the batch page with "Inspect". Both passed.
  - The gate after roasting still showed as pending. It was satisfied only by INS-10, started from the gate's own "Inspect" button.
  - This is by design, but someone who inspects from the batch page has no way to know.
  - **Possible improvement:** a note on the batch page, such as "This batch has a pending gate. Inspect it from the work order."
- **O7: A work order above the planned quantity is allowed, with only a note.** The plan line then shows "more than planned". This is reasonable for a planner, but a limit or an approval may be wanted.
- **O8: The reserved CUMIN lot does not show its expiry,** although the other lots offered do. The issue itself was correct: LOT-3, which expires in Feb 2027, was taken before LOT-2.
- **O9: Closing a recall does not reopen the question for recalls closed before the fix.** RCL-1 closed before H1 was fixed, so the 8 KG of PB-1 blend in its scope is still released and available. This test data is left as it is.
- **O4, carried from round 10: a product's own conversions are used only on BOM lines.** GMBLEND's 1 DRUM = 40 KG could not be used on its work orders, dispatches or transfers.
- **O5, carried from round 9 O3: an open breakdown entered by hand leaves the machine "available".** FFS-01 has an open stop from 26 Nov and is still listed as available.

These were checked and are not defects:
- **Work order report, 0 rows:** the round's work orders are planned for 1–2 Dec, outside the default period of 1 Sep to 29 Nov.
- **Production efficiency 2918.4%:** the harness starts and finishes each operation within seconds, against the planned minutes. The page shows both figures.

---

## 3. Test accounts and data

- **Organisation:** Narmada Agro Foods, GSTIN 24AAKCN6620B1ZT, Vadodara.
- **Users:** 23. All passwords are those of the test harness, and the mail is caught by Mailpit.

**Facilities**

| Code | Name | State | GSTIN |
|---|---|---|---|
| VDR-1 | Vadodara Spice Plant | Gujarat | 24AAKCN6620B1ZT |
| IND-1 | Indore Packing Plant | Madhya Pradesh | 23AAKCN6620B1ZV |
| KOL-1 | Kolkata Depot | West Bengal | 19AAKCN6620B1ZK |

**Suppliers**

| Code | Name | State |
|---|---|---|
| KSC | Kerala Spice Company | Kerala |
| RJS | Rajasthan Seeds | Rajasthan |
| PKF | Packfilm Industries | Maharashtra |
| SSW | Saurashtra Salt Works | Gujarat |

**Customers:** BBM (Bengal Bazaar Mart) and DGS (Deccan Grocers).

**Materials and products**

| Code | Kind | Unit | Conversions |
|---|---|---|---|
| CORI, CUMIN, PEPPER, CARDA | Material | KG | 1 BAG per item (CORI 1 BAG = 25 KG) |
| SALT | Material | KG | 1 BAG = 50 KG |
| POUCH | Material | PCS | 1 BUNDLE = 500 |
| GMBLEND | Semi-finished, process | KG | 1 DRUM = 40 (removed in stage 26) |
| GM100 | Finished, discrete | PCS | 1 CASE = 48 |
| GM500 | Finished, process | PCS | None, and no recipe |

**Records**

| Records | Contents |
|---|---|
| PO-1 to PO-5, GRN-1 to GRN-5 | Lots up to LOT-8 |
| INS-1 to INS-17 | INS-15 and INS-16 reject the recalled pouch stock (H1 re-test) |
| PP-1 | Production plan, approved |
| WO-1 to WO-4 | WO-2 blend (198 KG, closed short), WO-3 pouches (1880 received); WO-1 and WO-4 cancelled |
| PB-1, PB-2, PB-2-T1 | Production batches. PB-2 and PB-2-T1 are now rejected. |
| DSP-1 to DSP-3 | DSP-3 is the dispatch made after RCL-1 closed (H1) |
| RET-1, STR-1 | Return of 24, transfer of 200 to Kolkata |
| RCL-1, RCL-2 | RCL-1 closed before the fix; RCL-2 was the re-test of H1 |
| NCR-1 to NCR-6, CAPA-1, AUD-1 | |

---

## 4. Role-based testing

- **Maker/checker held throughout:**
  - Suppliers: approved by the second supplier manager.
  - Templates: written by the QE, published by the QM.
  - Production plans: the planner has no approve button; the production manager approved PP-1.
  - Work orders: the planner cannot approve or release.
  - Recall closure: requested by one QM, approved by the second.
  - CAPA verification and NCR closure: by the QM only.
- **Quality gates:** a gate is satisfied only by an inspection started from the gate, by someone who may inspect.
- **Pages opened by URL:** every page a role may not use shows "You do not have permission to do this". No hidden page offered an action. Billing is offered only to the owner.
- **Notifications seen, for the QM:** NCR_AWAITING_CLOSURE, CAPA_AWAITING_VERIFICATION, CALIBRATION_OVERDUE and INSPECTION_AWAITING_APPROVAL.

---

## 5. Workflows and scenarios

| Workflow | Result |
|---|---|
| Signup, invitations | Pass. All 22 invitations were accepted. |
| Facilities | Pass.<ul><li>Refused: Kolkata (West Bengal) with a Gujarat GSTIN.</li><li>Refused: a duplicate department code, overlapping and zero-length shifts, a break longer than its shift, and a duplicate holiday.</li></ul> |
| Master data, suppliers | Pass.<ul><li>Refused: a Maharashtra supplier with a Gujarat GSTIN.</li><li>Refused: a spec with its minimum above its maximum.</li><li>SALT (KG) in ML was refused until it had a conversion.</li><li>"bag" was refused as a duplicate of BAG.</li></ul> |
| Purchase orders, receiving | Pass.<ul><li>Refused: a delivery date before the order date, and 500.25 pouches.</li><li>Refused: 101 KG against 100 KG remaining, and cardamom lot KSC-A1, which expired on 1 Oct 2026 before it was received.</li></ul> |
| IQC, AQL | Pass.<ul><li>The pepper plan is level II, code letter K: 125 samples, accept on 7, reject on 8.</li><li>The pepper lot was rejected, raising NCR-1. The replacement LOT-8 passed.</li></ul> |
| Recipes, BOMs, routings | Pass.<ul><li>Saved: SALT 0.3 BAG and CARDA in GM on the recipe. The pouch BOM shows "100 GM (0.1 KG)".</li><li>Refused: a batch size of 0, PEPPER and CORI in PCS ("Add a unit conversion"), a duplicate CORI line, and an Indore work centre on a Vadodara routing.</li><li>A final-release checkpoint with an in-process template was refused: "Final release takes a final (FQC) inspection template."</li></ul> |
| Production plans | Pass.<ul><li>Refused: a negative quantity, and a line due on 15 Jan 2027 for a December plan.</li><li>PP-1 was approved by the production manager, and the work orders were raised from its lines.</li><li>A cancelled work order stops counting toward "Ordered".</li></ul> |
| Work orders, issue | Pass.<ul><li>Cumin was issued from LOT-3 (expires Feb 2027) before LOT-2.</li><li>1900.5 pouches was refused (a whole number is needed).</li></ul> |
| Quality gates | Pass.<ul><li>"Operation 10 cannot be completed until its quality checks pass. Moisture after roasting is pending."</li><li>INS-10 from the gate satisfied it (see O6).</li><li>Dispatch was blocked until the final-release gate passed (INS-12).</li></ul> |
| FQC, OQC, close short | Pass.<ul><li>The blend: 198 KG received, released, and WO-2 closed short.</li><li>The pouches: 1880 received; OQC passed (INS-13).</li></ul> |
| Dispatch, returns | Pass.<ul><li>DSP-1: 1000 to BBM. DSP-2: 600 to DGS.</li><li>Refused: 10.5 pouches, and more than the 1880 available.</li><li>Return RET-1 of 24 passed its inspection and went back to stock (304 available).</li></ul> |
| Stock transfer, traceability | Pass.<ul><li>Refused: 2.5 pouches, and more than the 304 available.</li><li>200 pouches arrived at Kolkata as PB-2026-00002-T1.</li><li>Searching "RJS-U2" or "cumin" finds the lots.</li></ul> |
| Recall | **Failed on H1, then passed after the fix.**<ul><li>RCL-1 on PB-1, Class I, reported to FSSAI.</li><li>Dispatch of PB-2-T1 at Kolkata was refused while the recall was open.</li><li>Closure was refused while customers were unresolved.</li><li>Resolving needs an acknowledgement first.</li><li>After the fix, RCL-2 on PB-2: closure was refused while 104 + 190 PCS were on hand, then refused for the 104 still at Vadodara once Kolkata's stock was rejected. Once both were rejected, the request went through and the second QM closed it. Neither batch is offered for dispatch now.</li></ul> |
| Calibration, downtime | Pass.<ul><li>Refused: a duplicate ID (ma-01), and 0 days.</li><li>The overdue BAL-01 is not offered on an inspection.</li><li>Refused downtime entries: one starting in the future, an overlapping one, and one ending before it starts.</li></ul> |
| NCR to CAPA | Pass, through the full lifecycle. NCR-1 led to CAPA-1, which was verified effective; both were closed. Finishing an empty root cause analysis is refused. |
| Process audit | Pass. A finding raised NCR-6, and closure is refused while it is open. |
| Reports, analytics, billing | Pass.<ul><li>12 reports, each with PDF and Excel downloads. The viewer is offered 11, without OEE.</li><li>Analytics, production analytics, control charts and the dashboard showed no errors.</li><li>Billing shows 3 of 5 facilities and 23 of 50 users.</li></ul> |
| Conversions after use | Pass.<ul><li>Removing CORI's BAG rule was refused ("entered in BAG on purchase orders"), as was SALT's ("on BOMs or recipes").</li><li>GMBLEND's unused DRUM rule was removed.</li><li>GMBLEND's unit cannot change while it is on production batches.</li></ul> |
| Accessibility | Pass. No axe violations on 8 pages. |

---

## 6. Fix status

**Restart, 29 Nov:** round 11 was restarted from signup after the H1 fix, and that run does not count as a verification. A wrong button name in the test harness left the production plan in draft, so stages 12 to 18, including the recall, failed. It was stopped at stage 22. The H1 re-test below is the one made in the original run.

H1 was merged in PR #192, with the approval check following in PR #193. The images were rebuilt, and the fix was re-tested in the browser on the Narmada Agro Foods organisation. O4 to O9 are still open.

| ID | Fix | Tests | Re-tested |
|---|---|---|---|
| H1 | The closure review lists recalled batches that are not rejected and still have stock (`stockOnHand`). Closure is refused while any is listed, unless the request confirms it is cleared for sale (`releaseStock`). The approval did not check again until PR #193. The recall page shows "Still in your plants", and offers the confirmation box only while there is stock. | `RecallIT`: recalledStockStillOnHandMustBeRejectedBeforeClosure, recalledStockClearedForSaleIsConfirmedWithTheClosureRequest; whatIsMadeFromARecalledBatchIsHeldUntilTheRecallCloses was updated to confirm the release. `RecallPdfSamplesTest` was updated for the new field. | RCL-2 on PB-2. Closure was refused, naming both batches. INS-15 rejected PB-2-T1 at Kolkata, and closure was refused again for PB-2 at Vadodara. INS-16 rejected PB-2, after which "Still in your plants" read "None". The request went through, and the second QM closed the recall. Neither batch is offered for dispatch. |

Checks:
- **Backend:** `mvn verify` ran 209 unit tests and 811 integration tests, all passing.
- **Frontend:** tsc and eslint are clean, and vitest has 235 tests passing.
