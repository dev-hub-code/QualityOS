# Human testing report, round 10: QualityOS

**Date:** 28 Nov 2026
**Build:** Docker images built from `dev` at e8b2ae5. This includes unit conversions phase 1 (PR #189) and the round 9 fixes (PR #190).
**How it was tested:** In a real Chromium browser, through the UI, the way people use it. Each user had their own browser profile and login. Each step was done by the role that does it in a real plant. The API and database were used only to read back what was stored.

**What is new in this round:**
- **A discrete electronics maker:** Kaveri Lumens, which makes LED bulbs.
  - Plants: Peenya in Bengaluru (Karnataka) and Hosur (Tamil Nadu).
  - A depot at Noida (Uttar Pradesh).
- **A two-level BOM, for the first time with unit conversions:**
  - A 9 W LED module (semi-finished) is built from:
    - LEDs, entered on the BOM as **0.00225 REEL** (1 REEL = 4000 PCS).
    - A driver IC and a metal-core PCB.
    - Solder paste in **GM** (it is kept in KG).
  - The bulb is built from:
    - The module.
    - A housing.
    - Potting compound in **ML** (it is kept in KG; 1 LTR = 1.4 KG).
- **Buying in packs:**
  - LEDs and driver ICs in reels.
  - PCBs in panels of 12, including a refused 2.4 PANEL (28.8 pieces).
  - Housings in cartons of 100.
  - Potting compound in 5 kg cans, and solder paste in 0.5 kg jars.
- **Product conversions:** a carton of 50 bulbs and a carton of 200 modules.
- **Rework of flickering bulbs:**
  - Raised from the test operation.
  - The parts were replaced, then the bulbs were reinspected.
  - The rework order was closed on the reinspection.
- **A recall of the module batch** that reaches the bulbs built from it, including bulbs transferred to Hosur.

---

## 1. Summary

| | |
|---|---|
| Workflows tested | <ul><li>Signup and invitations</li><li>Facilities</li><li>Master data and supplier approval</li><li>Units of measure and item conversions</li><li>Purchasing and receiving in packs</li><li>Templates and IQC</li><li>**Discrete BOMs and routings (two levels)**</li><li>Work orders</li><li>Material issue through conversions</li><li>Shop floor</li><li>IPQC and FQC</li><li>Close short</li><li>**Rework order and reinspection**</li><li>Dispatch, returns and return inspection</li><li>Stock transfer, traceability, and a recall with regulator details</li><li>Calibration and downtime</li><li>NCR to CAPA</li><li>Process audit</li><li>Reports and analytics</li><li>Billing</li><li>Conversions after use</li></ul> |
| Not repeated this round | <ul><li>Recall acknowledgement and closure (round 9 covered them).</li><li>Measurements against limits on the shop floor (round 9 covered them).</li></ul> |
| Users | 23: an owner, then 2 per role (11 roles) |
| Pages opened by URL | Each restricted page, as a Viewer, an Auditor, an Operator, an Inspector and a Supplier Manager |
| Accessibility | axe (WCAG 2.1 AA) on 8 pages, all clean: <ul><li>Return</li><li>Reports</li><li>BOM</li><li>Work order</li><li>Rework orders</li><li>Recall</li><li>Materials</li><li>Units</li></ul> |
| Issues found | **None.** No defect was found that needed a code change. |
| Observations | 5 (O1 to O5), listed below. None blocks work. O2 and O3 are now fixed and re-tested in the browser. |
| Restarts | None |

---

## 2. Issues

No new defects were found. Every rule tested held, and every quantity converted correctly through the item's own conversion:

| Check | Result |
|---|---|
| LEDs on the module BOM | 500 modules need 4500 PCS of LEDs (0.00225 REEL × 500 × 4000). |
| Solder paste issued | 0.4 KG (0.8 GM × 500). |
| Potting compound issued | 2.016 KG (3 ML × 480 × 1.4 KG/L). |

### Observations

- **O1: A rework order can be raised for a product that has no in-process template, and it then cannot be reinspected.**
  - **What happened:**
    - BLB9 had only a final (FQC) template.
    - The rework order was raised, approved and worked without any warning.
    - At reinspection it was refused: "No published template fits this inspection. Publish an in-process (IPQC) template for BLB9 first."
    - Until then, the batch could not be received as finished goods.
  - **Why it is not a defect:** the rule is correct. A batch still in production takes in-process inspections, and the message says exactly what to publish.
  - **Done to continue:** the QE published IPQC-BLB, and the reinspection, closure and finished-goods receipt went through.
  - **Possible improvement:** a warning when the rework order is raised.
- **O2 (fixed): A BOM line entered in another unit does not show the stock equivalent.**
  - The LED line reads "0.00225 REEL".
  - A purchase order line reads "3 REEL (12000 PCS)".
  - "0.00225 REEL (9 PCS)" would be easier to check.
- **O3 (fixed): The inspection page shows the lot only in the stock unit.** The lot was received as "2 REEL (8000 PCS)", but the inspection shows "8000 PCS". This is correct, but not what the receiving clerk typed.
- **O4: A product's own conversions are used only on BOM lines.**
  - BLB9 has 1 CTN = 50 PCS.
  - Work orders, dispatches, transfers and returns are entered only in PCS.
  - This matches the phase 1 scope. Packs on outgoing documents would need a later phase.
- **O5, carried from round 9 O3: an open breakdown entered by hand leaves the machine "available".** AT-01 has an open stop and is still listed as available.

Not a defect: production analytics showed "Efficiency 150000%" and "OEE 0.2%". The test harness started and completed each operation within seconds, against 300 planned minutes, so these figures are correct for what was recorded. Rounds 8 and 9 showed the same effect.

---

## 3. Test accounts and data

- **Organisation:** Kaveri Lumens Pvt Ltd, GSTIN 29AAHCK5512F1ZK, Peenya Industrial Area, Bengaluru.
- **Users:** 23. All passwords are those of the test harness, and the mail is caught by MailHog.

**Facilities**

| Code | Name | State | GSTIN |
|---|---|---|---|
| BLR-1 | Peenya Lighting Plant | Karnataka | 29AAHCK5512F1ZK |
| HSR-1 | Hosur Assembly Plant | Tamil Nadu | 33AAHCK5512F1ZV |
| NOI-1 | Noida Depot | Uttar Pradesh | 09AAHCK5512F1ZM |

**Suppliers**

| Code | Name | State | Notes |
|---|---|---|---|
| SLT | Sigma LED Technologies | Maharashtra | |
| PCW | Precision Circuit Works | Telangana | |
| AHX | Annapurna Housings | Rajasthan | Rejected, resubmitted, then approved |
| CHM | Chemtronics Materials | Delhi | |

**Customers**

| Code | Name | Region |
|---|---|---|
| ELM | Electromart Lucknow | Uttar Pradesh |
| VLD | Vidyut Lights Distributors | Kerala |

**Materials and their conversions**

| Code | Stock unit | Conversions |
|---|---|---|
| LED28 | PCS | 1 REEL = 4000 |
| DRVIC | PCS | 1 REEL = 3000 |
| PCBMC | PCS | 1 PANEL = 12 |
| HOUS9 | PCS | 1 CTN = 100 |
| EPOXY | KG | 1 CAN = 5, 1 LTR = 1.4 |
| SOLDER | KG | 1 JAR = 0.5 |

**Products and their conversions**

| Code | Type | Conversions |
|---|---|---|
| LEDMOD9 | Semi-finished | 1 CTN = 200 (later removed) |
| BLB9 | Finished | 1 CTN = 50 |
| BLB12 | Finished | None |

**Units added:** REEL, PANEL, CTN, CAN and JAR, with no factor, plus DOZ = 12 PCS.

**Records**

| Records | Contents |
|---|---|
| PO-1 to PO-5 | In REEL, PANEL, CTN, CAN and JAR |
| GRN-1 to GRN-5 | LOT-1 to LOT-9 |
| INS-1 to INS-11 | |
| WO-1 | 500 modules, closed short at 496 |
| WO-2 | 480 bulbs, completed |
| PB-1, PB-2, PB-2-T1 | Production batches |
| RW-1 | Rework order |
| DSP-1 | Dispatch |
| RET-1 | Return |
| STR-1 | Stock transfer |
| RCL-1 | Recall |
| NCR-1 to NCR-7 | |
| CAPA-1 | |
| AUD-1 | |

---

## 4. Role-based testing

- **Maker/checker held throughout:**
  - Suppliers: approved by the second supplier manager. A rejection needs a reason.
  - Templates: written by the QE, published by the QM.
  - BOMs and routings: the submitter could not approve them; the second production manager did.
  - Work orders: the planner cannot approve or release.
  - Rework order: the raiser could not approve it; the second production manager did.
  - CAPA verification and NCR closure: by the QM only.
- **Pages opened by URL:** every page a role may not use shows "You do not have permission to do this". No hidden page offered an action.
- **Notifications seen:**
  - SUPPLIER_REJECTED and SUPPLIER_AWAITING_APPROVAL.
  - REWORK_AWAITING_INSPECTION and INSPECTION_DISPOSITION_RECORDED, for the inspector.
  - CALIBRATION_OVERDUE, NCR_AWAITING_CLOSURE and CAPA_AWAITING_VERIFICATION, for the QM.

---

## 5. Workflows and scenarios

| Workflow | Result |
|---|---|
| Signup, invitations | Pass. Signup guards held, and all 22 invitations were accepted. |
| Facilities | Pass.<ul><li>Refused: Noida (Uttar Pradesh) with a Karnataka GSTIN.</li><li>Refused: a wrong check character.</li><li>Refused: overlapping and zero-length shifts, a break longer than its shift, and a duplicate holiday.</li></ul> |
| Master data, suppliers | Pass.<ul><li>Refused: a Rajasthan supplier with a Karnataka GSTIN.</li><li>Refused: a spec with its minimum above its maximum.</li><li>EPOXY (KG) in ML on a material list was refused until it had a conversion.</li></ul> |
| Units, item conversions | Pass.<ul><li>"reel" was refused as a duplicate of REEL.</li><li>DOZ is not offered as a rule on LED28, because it is the same kind as PCS.</li><li>BLB9's unit cannot change while it has conversions.</li></ul> |
| Purchase orders | Pass.<ul><li>LED28 is offered PCS, DOZ and REEL.</li><li>2.4 PANEL was refused: "PCBMC is counted in PCS, so give a whole number, not 28.8."</li><li>A delivery date before the order date was refused.</li><li>The order shows "3 REEL (12000 PCS)".</li></ul> |
| Receiving | Pass.<ul><li>2 REEL + 1.5 REEL + 1 REEL was refused: "Line 1, LED28: this receipt comes to 14000 PCS, but only 12000 PCS remains to be received."</li><li>2 REEL + 4000 PCS was accepted.</li><li>Refused: 2.4 PANEL, and an expired housing batch.</li><li>Accepted: 48 PANEL (576 PCS), 6 CTN (600 PCS), 2 CAN (10 KG) and 2 JAR.</li></ul> |
| Templates, IQC | Pass.<ul><li>LED reel SLT-R2 failed flux (critical) and was rejected, raising NCR-1.</li><li>Housings were conditionally accepted, raising NCR-2.</li><li>A send-back needs a note.</li></ul> |
| BOMs, routings | Pass.<ul><li>Saved: 0.00225 REEL of LEDs, 0.8 GM of solder and 3 ML of potting compound.</li><li>Refused: EPOXY in PCS ("Add a unit conversion"), a second LED line, and a Hosur work centre on a Peenya routing.</li><li>The bulb is not offered in its own BOM.</li><li>The module is offered as "made in-house".</li></ul> |
| Work orders, issue | Pass.<ul><li>Issued, converted: LEDs 4500 PCS, driver ICs 500 PCS, PCBs 500 PCS and solder 0.4 KG.</li><li>480.5 bulbs was refused (a whole number is needed).</li><li>The bulb order issued 480 modules from PB-1, 480 housings and 2.016 KG of potting compound.</li></ul> |
| Shop floor | Pass.<ul><li>501 against 500 was refused.</li><li>Module WO: 496 good, 4 scrapped (solder defect).</li><li>Bulb WO: 470 good, 10 marked for rework (flicker).</li></ul> |
| IPQC, FQC, close short | Pass.<ul><li>Receiving 496 of 500 needs a reason.</li><li>FQC-MOD passed.</li><li>WO-1 was closed short.</li></ul> |
| Rework | Pass, after publishing IPQC-BLB (see O1).<ul><li>Refused: 11 of 10, and a work centre at another plant.</li><li>Approved by the second production manager.</li><li>Complete is refused while a step is not done.</li><li>The reinspection of 10 PCS passed, and the order was closed on it.</li><li>The finished-goods receipt took all 480.</li></ul> |
| Dispatch, returns | Pass.<ul><li>Refused: 10.5 bulbs, and a future date.</li><li>150 bulbs went to Vidyut.</li><li>Return: 201 was refused; 5 were accepted, raising NCR-5.</li><li>The return inspection failed on flux and the goods were rejected (NCR-6).</li></ul> |
| Stock transfer, traceability | Pass.<ul><li>Refused: 2.5 bulbs; also 9999, with "only 330 available" (480 − 150).</li><li>50 bulbs arrived at Hosur as PB-2026-00002-T1.</li><li>Searching "SLT-R1" or "2835" finds the lots.</li><li>LOT-1 traces through the module batch to the bulb batch and to Vidyut.</li></ul> |
| Recall | Pass.<ul><li>The recall of module batch PB-1 was reported to BIS as Class II.</li><li>Dispatch was refused for the recalled modules, for the bulbs built from them (PB-2), and for the bulbs transferred to Hosur (PB-2-T1).</li></ul> |
| Calibration, downtime | Pass.<ul><li>Refused: a duplicate ID, and 0 days.</li><li>The overdue LUX-01 is not offered on an inspection.</li><li>Refused downtime entries: one starting in the future, an overlapping one, and one ending before it starts.</li></ul> |
| NCR to CAPA | Pass, through the full lifecycle. NCR-1 led to CAPA-1, which was verified effective; both were closed. |
| Process audit | Pass. A finding raised NCR-7, and closure is refused while it is open. |
| Reports, analytics, billing | Pass.<ul><li>12 reports, each with PDF and Excel downloads.</li><li>Analytics, control charts and the dashboard showed no errors.</li><li>Billing shows 3 of 5 facilities and 23 of 50 users.</li></ul> |
| Conversions after use | Pass.<ul><li>Removing LED28's REEL rule was refused, as was EPOXY's LTR rule ("entered … on BOMs or recipes").</li><li>LEDMOD9's unused CTN rule was removed.</li><li>LEDMOD9's unit cannot change while it is on production batches.</li></ul> |
| Accessibility | Pass. No axe violations on 8 pages. |

---

## 6. Fix status

After round 10, the user asked for O2 and O3 to be fixed. Both are fixed in the working tree (not yet committed). The images were rebuilt, and both fixes were re-tested in the browser on the Kaveri Lumens organisation. O1, O4 and O5 are still open.

| ID | Fix | Tests | Re-tested |
|---|---|---|---|
| O2 | Each BOM or recipe line in another unit than its component's own carries what it comes to in that unit (`stockQuantity`, `stockUomId`). The line then reads "0.00225 REEL (9 PCS)". A line in the component's own unit is unchanged. | `ItemUnitConversionIT` (aBomLineInAnotherUnitShowsWhatItComesToInTheItemsOwnUnit) | LEDMOD9 BOM: "0.00225 REEL (9 PCS)" and "0.8 GM (0.0008 KG)". BLB9 BOM: "3 ML (0.0042 KG)". The PCS lines are unchanged. |
| O3 | A lot's inspection shows the lot as it was counted at receipt, such as "2 REEL (8000 PCS)", while the inspection covers the whole lot as received. The receipt's entered quantity and unit are passed through to the inspection detail. | `ItemUnitConversionIT` (anInspectionOfALotCountedInDrumsShowsItAsReceived) | INS-1 "2 REEL (8000 PCS)", INS-5 "6 CTN (600 PCS)", INS-6 "2 CAN (10 KG)". Unchanged: INS-2 "4000 PCS" (received in PCS) and the batch inspection INS-7 "500 PCS". |

Checks:
- **Backend:** `mvn verify` ran 209 unit tests and 809 integration tests, all passing. The full run crossed midnight, and 28 tests in 9 classes that compare dates against today failed then. All 9 classes pass when re-run.
- **Frontend:** tsc and eslint are clean, and vitest has 235 tests passing.
