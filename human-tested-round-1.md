# Human testing report, round 1 (new series): QualityOS

**Date:** 30 Nov 2026
**Build:** `dev` at 5888520 (PR #196, migration V83), then rebuilt twice from the working tree with the fixes below.
**How it was tested:** scripted flows in headless Chromium, each user with their own profile and login. Steps marked *API* were sent from a logged-in browser session without using the form. The database was only read.

This starts a new series, after all data except the platform admin was removed. Rounds 1 to 12 of the old series are in `human-tested.md` and `human-tested-round-3.md` to `-12.md`. The round is a full regression on a new company, then targeted tests of PR #195 (expiry, returns after a recall, breakdowns) and PR #196 (serials by product, packs, yield, certificates).

---

## 1. Summary

| | |
|---|---|
| Result | 1 high, 2 medium and 3 low defects, and 1 gap found in review. All fixed. |
| Regression | Stages 1 to 26 passed. No defect in older features, recall closure included. |
| Fix checks | 209 unit, 846 integration and 240 frontend tests pass. 11 of 11 backend mutations were caught. |
| Accessibility | axe on 11 pages, no violations. Open dialogs were not scanned. |
| Users | 23 in 11 roles |

## 2. Issues

### H1 (high, fixed): one stray serial number made a whole batch undeliverable
- **What happened:** DSP2 is set to have no serial numbers, but its batch page offered "Add serial numbers" and took one. The batch then refused to leave without 5 numbers, and only one existed. TRIBULK, kept in KG, took one too (*API*), and 2.5 KG of it could not be sent.
- **Cause:** the product's rule was checked on work orders and on the product form, not where numbers are added.
- **Fix:** such numbers are refused and the button is hidden. A weighed batch that already has one leaves by weight. Re-tested.
- **Left over:** PB-2026-00007 (DSP2) still holds its one number, because numbers cannot be removed. Setting the product back and registering the rest should free it. That was not tried.

### M1 (medium, fixed): editing an order lost the cartons it was typed in
- **What happened:** WO-2026-00007 was raised as 4 CTN5. Changing only its note turned "20 PCS (4 CTN5)" into "20 PCS". The quantity was not affected.
- **Fix:** the form opens with what was typed. Re-tested with two note-only edits.

### M2 (medium, fixed): the certificate blamed one result for another's failure
- **What happened:** a dose failed, and the finish, which has no pass or fail rule, was printed as "Not accepted on review". The reviewer had failed the inspection as a whole.
- **Fix:** it now reads "No pass or fail rule". Re-tested on the PDF of PB-2026-00003.

### L1 (low, fixed): unit lists offered units that cannot apply
Brinell and millimetre were offered for a product in KG. Only units that convert are offered now. Re-tested on work order, start batch, dispatch, transfer and return. *Correction (round 2): material-use and correction forms were missed, and are fixed in round 2.*

### L2 (low, fixed): a refused certificate led to raw JSON
Found from the code: the link opened the API directly. The reason now shows beside the button. Re-tested on the recalled PB-2026-00002.

### L3 (low, fixed): stored zeros in edit forms
"85.000" and "40.000000". Covered by unit tests; not re-tested on every form.

### Gap found while reviewing the M1 fix (fixed)
A conversion could be removed while a draft order used it, so an order opened as "4 CTN5" could have been saved as 4 pieces. This never shipped. The removal is now refused while the order can still be edited. Re-tested (*API*).

## 3. Observations (not changed)

- **O12:** a counted product with numbers on only some units cannot send the others until the rest are registered, and numbers cannot be removed.
- **O13:** a batch past its expiry still gives a certificate. The date is printed. Needs a product decision.
- **O14:** an accepted return of a batch that was rejected can itself be accepted (2 PCS of PB-2026-00002, with a reason because its recall had closed). The batch stays rejected and was not offered for dispatch, so nothing became sellable.
- **O15:** work orders may exceed their plan line, with a label only.
- **O16 (withdrawn):** this said a shipment that left before its batch expired cannot be confirmed afterwards. That was wrong. Expiry is checked against the shipping date entered, not today. The four refusals were right: their shipping date was after the expiry date.
- **O5** (breakdown left the machine available) and **O10** (returns after closure) of the old series are closed by PR #195, tested below.

## 4. Accounts and data

Sahyadri Herbals, with the same name and GSTIN as round 12 because the scripts depend on them. Plants NSK-1 and HBL-1, depot HYD-1. Products TRIBULK (KG), TRI100 (PCS), DSP1 (PCS, always serials, yield 85 to 105%, carton of 5) and DSP2 (PCS, no serials). Passwords are those of the test harness, and mail goes to Mailpit.

## 5. Roles

| Check | Result |
|---|---|
| Certificate: owner, QM, inspector, viewer, auditor, production manager | Given |
| Certificate: operator, supplier manager, planner | Refused, and not offered |
| Planner submits or approves a plan | Not allowed |
| Requester approves own recall closure | Not offered |
| Every page, for viewer, auditor, operator, inspector, supplier manager and planner | Denied or shown as their role says; no unexpected server errors |

## 6. Workflows

| Area | Result |
|---|---|
| Regression | Signup, invitations, purchasing, inspection, plans, recipe and BOM orders, gates, rework, dispatch, transfers, returns, recall, calibration, downtime, NCR, CAPA, audit, 12 reports, analytics, notifications, conversions: passed |
| Recall closure A to F | Every block from rounds 11 and 12 held. F: an undecided return refused approval, then closed once settled. |
| Yield | 16 of 20 and missing or repeated serials refused; 18 of 20 needed no yield or material reason. On a batch, 80% and 110% refused without a reason. |
| Packs | 8 CTN5 became 40 PCS on a plan. 0.5 CTN5, 0.3 CTN5 and DRUM refused. Dispatch and transfer in cartons worked. |
| Serials, transfer | None, too few, repeated and another batch's refused. A cancel gave them back; a unit in transit could not be sent. The depot could not send a unit that stayed behind. |
| Serials, returns (*API*) | None, wrong count, another line's and twice refused. A reversed dispatch freed its units. |
| Serials, at once (*API*) | 8 dispatches of one unit: 1 succeeded. 4 dispatches against 4 transfers: 1 succeeded. 6 returns: 1 succeeded. |
| Serials, size (*API*) | 10,000 registered in 0.7 s, 5,000 dispatched in 0.4 s, 2,000 returned in 0.3 s, 10,001 refused. |
| DSP2, organisation set to track serials | Not asked for on receipt |
| Certificate | Given for accepted and conditional batches. Refused before inspection and for a recalled batch and its transferred part. |
| Expiry | Later date refused. After expiry: dispatch, override, shipment and transfer refused; not offered to dispatch. |
| Return after recall closure | Acceptance refused without a reason, accepted with one |
| Breakdown | PUL-01 went to breakdown, and back to available when the stop ended |

## 7. Not covered

- Certificates for a single-plant user and from the dispatch page's button, and a certificate after a rejection (these have integration tests, except the button).
- The fixed plan-line and batch-completion forms were not opened again in the browser.
- Using an expired batch in production, rework orders by carton, offline inspections, payments, mobile screens, and a company outside India (item 3, paused).

## 8. Test faults, not defects

- One step in stage 14 stopped with an error: the script waited for a button after an order was correctly refused release for want of a recipe.
- A wait matched its own process and wasted about 25 minutes.
- An order of 9 CTN5 was raised by accident and cancelled.
- A script saved the wrong dispatch id, so "ship after expiry" was first tried on another dispatch. It was repeated correctly.
- The first attempt at scenario F stopped on missing helpers and an open return. It was repeated.
- The stray numbers of H1 remain on PB-2026-00001 and PB-2026-00007.

## 9. Fix status

All fixed in the working tree on branch `test/round-13`. **Not committed.** No migration is needed.
