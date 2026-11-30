# Human testing report, round 2 (new series): QualityOS

**Date:** 30 Nov 2026
**Build:** `dev` at 4b290d1 (PR #197), then rebuilt once with the fixes below. Regression and section 6 ran on PR #197's code; the fixes' re-test and recall scenario F ran on the rebuild.
**How it was tested:** scripted flows in headless Chromium, each user with their own login. *API* marks steps sent from a logged-in session without the form.

A new company was created for this round. The old-series round 2 is in `human-tested.md`.

---

## 1. Summary

| | |
|---|---|
| Result | 2 low defects, both fixed and re-tested |
| Regression | Stages 1 to 26 passed, with the same results line for line as round 1 apart from the fixes and generated values |
| Time | 12 minutes for stages 1 to 26. In round 1 it took over an hour. |
| Tests | 209 unit, 847 integration and 244 frontend pass; 7 of 7 mutations caught |
| Accessibility | axe on 8 pages and on 5 open forms, no violations |
| Users | 23 in 11 roles |

## 2. Issues

### L1 (low, fixed): material-use forms still offered units that cannot apply
- **What happened:** "Record material used" offered Brinell, °C and every other unit for salt. The lot and consumption correction forms did the same.
- **Cause:** round 1 fixed this only on the forms it listed, so its "Only units that convert are offered now" claimed too much.
- **Fix:** they offer the chosen lot's or batch's units. A correction that names no lot or material still offers every unit, since there is nothing to convert to.
- **Re-tested:** SALT, HARIT and TRIBULK, 500 GM used as 0.5 KG, and both correction forms.

### L2 (low, fixed): the order of units in a list changed
POUCH showed PCS, BUNDLE, DOZ in one company and PCS, DOZ, BUNDLE in the next. They now follow the order of the units page. Covered by a test; not looked at again on screen.

### Observations
- **O17:** one dispatch of 5,000 serials took 4.1 s, right after 10,000 were registered. Round 1 took 0.4 s, and two dispatches of 1,500 afterwards took 0.13 s each. Not explained.
- The Unit list of a BOM or recipe line, where a unit is required, was not changed.
- **O12 to O15** of round 1 are still open. O13 (certificate of an expired batch) needs a product decision. O16 was wrong and is withdrawn; see round 1.

## 3. How it was made faster
Fixed sleeps end as soon as the page is quiet (nothing loading, page unchanged), a click or fill waits at most 5 s instead of 30 s, a page load at most 10 s, a flow 60 s by default instead of 600 s, and the role scans run side by side. To check that no step was skipped, every stage's output was compared with round 1's.

## 4. Accounts and data
Sahyadri Herbals (new, same name and GSTIN as round 1). Same plants and products as round 1. `viewer2` and `qe2` are limited to HYD-1.

## 5. Roles

| Check | Result |
|---|---|
| Six roles on every page | As round 1 |
| User limited to HYD-1 | Certificate of the batch received there: given. Of the Nashik batch, a rejected batch and the Nashik dispatch: not found. Pages of those: not found. |
| Requester approves own recall closure | Not offered |

## 6. Workflows

| Area | Result |
|---|---|
| Round 1 fixes | Order edit keeps "4 CTN5"; yields show 85 and 105; only converting units on plan line, order, dispatch, transfer, return, batch completion; no serials button on DSP2 |
| Plan in cartons | 0.5 CTN5 refused; 8 CTN5 became 40 PCS; line edit saved unchanged |
| Batch in cartons | 2 CTN5 planned and completed as 10 PCS |
| Certificate | From the dispatch page (customer, dispatch, 5 PCS). Transferred batch says "made as PB-2026-00003". Rejected batch refused. Dispatch that did not send the batch refused. |
| Expiry | An expired batch was refused as a material (*API*) and not offered. Its transferred part expired with it. |
| Serials (*API*) | 10,000 registered in 0.8 s, 10,001 refused, 2,000 returned in 0.1 s; a second return and a wrong count refused |
| At once (*API*) | 8 dispatches of one unit: 1 succeeded. 4 dispatches against 4 transfers: 1. 6 returns: 1. |
| Recall closure A to F | All blocks held; closed only after the open return was inspected and the stock on hand confirmed |
| Mobile | 390 and 768 px wide: 6 pages with no sideways scroll, dispatch form fits and can be saved |

## 7. Not covered
Offline inspections, payments, rework orders by carton, a company outside India (item 3, paused). Returns after recall closure and ending a breakdown were not repeated; they passed in round 1 and that code has not changed.

## 8. Test faults, not defects
- The regression's one script error is the same as round 1's: it waits for a button after an order is correctly refused release.
- Four setup scripts failed on first run: one expected DRUM to be offered, the ones after it depended on its plan, one matched two checkboxes, and one saved the wrong dispatch. Each was corrected and run again.
- An old script called a shipment address that does not exist; the step was repeated with the right one.
- A command waited for input by mistake for two minutes.

## 9. Fix status
Both fixed in the working tree on branch `fix/round-2-findings`. No migration.
