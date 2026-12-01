# Analytics definitions

Every figure covers the chosen period, by the organisation's calendar, unless it says "now". A rate with nothing to
measure shows "No data", never 0%.

| Figure | Definition |
|---|---|
| Inspections decided, passed, failed | Inspections with a final result, approved in the period |
| Pass rate | Passed / decided |
| Open NCRs | Now: not closed, rejected or cancelled |
| NCRs closed | Closed in the period |
| Open CAPAs | Now: not closed or cancelled |
| Overdue CAPAs | Now: open, with a target date before today |
| Supplier lot rejection | Receiving lots rejected / lots with a final disposition. A lot on hold is not counted yet |
| Material rejection | Quantity in rejected lots / quantity in lots with a final disposition. Quantities are converted to the base unit of their kind; kinds that cannot be added each get a rate, weighed by their lots |
| Defect rate | Results that failed / results that passed or failed. Results awaiting review are left out |
| First pass yield | Production batches whose first decided inspection passed / batches first decided in the period. Inspections of returned goods are left out |
| Inspection turnaround | Mean time from creating an inspection to approving it |

The Pareto and the category split count NCRs raised in the period, without rejected or cancelled ones. NCR age counts
open NCRs now. Supplier scorecards show rejection and NCR counts, with no composite score.

## Scope

- An inspection, batch, instrument and audit belong to their own facility.
- An NCR belongs to the facility recorded on it, which comes from what raised it or is chosen when it is raised by hand.
  A CAPA takes the facility of its NCR, or the one chosen for it.
- A record with no facility, such as an older manual NCR, is left out for a member limited to certain facilities and
  whenever a facility is chosen.

## Production analytics

The overview, and so the dashboard and analytics page, carries a few production figures for people with
`WORK_ORDER_VIEW`:

| Figure | Definition |
|---|---|
| Open work orders | Now: approved, released, in progress or on hold |
| Late work orders | Now: open, with a planned end before today |
| Work orders completed | Completed in full or short in the period |
| Completed on time | Completed on or before the planned end / completed in the period |
| Shop-floor loss | Rejected and scrapped / processed, from shop-floor reports in the period, reversals netted out |
| Unplanned downtime | Minutes of stops other than planned maintenance that began in the period, to its end or now |

The work order, production quality and downtime reports export the same records as PDF and Excel. The OEE report
(one row per machine and one for all machines, with notes where a figure is not known) and the production cost report
(orders closed in the period, planned against actual, with a total row) take their figures from production analytics
and costing, so they match the production analytics page.

Production analytics is a separate page, behind `PRODUCTION_ANALYTICS_VIEW`. The full rules are in
[MANUFACTURING.md](MANUFACTURING.md), under OEE and analytics.

| Figure | Definition |
|---|---|
| Planned production time | The facility's shift time, less planned downtime |
| Availability | Running time on the machine less setup / planned production time, capped at 100% |
| Performance | Ideal cycle time × units reported / running time less setup. The ideal cycle is the routing's run time per unit |
| Quality | Good units / units reported |
| OEE | Availability × performance × quality |
| Utilisation | Running time, setup included / shift time |
| Rejection, scrap and rework rates | From operation reports, with reversals netted out |
| Efficiency | Planned minutes / running minutes of operations completed in the period |
| Material variance | From finished-goods receipts |

A figure that cannot be worked out, with no shifts or nothing reported, shows "Not known", never zero. Cost figures
appear only with `PRODUCTION_COST_VIEW`.

## Control charts

Under Insight → Control charts, for people with both `REPORT_VIEW` and `INSPECTION_VIEW`. They read submitted, approved
and completed inspections at their submission time.

| Figure | Definition |
|---|---|
| Automatic choice | X̄-R when at least half the subgroups, and at least two, have 2 to 25 readings. Otherwise I-MR |
| X̄-R | One point per inspection. Those with one reading, or more than 25, are left out and counted |
| I-MR | One point per reading, with the moving range from the one before |
| Limits | Each X̄-R point's limits step with its own sample size, around one shared estimate of σ |
| Signals | A point or range beyond its limits, or 8 or more in a row on one side of the centre line |
| Cp and Cpk | Against the latest charted inspection's specification, from the variation within subgroups. Cp needs both limits |
| Preliminary | Fewer than 25 points, so limits and capability are not yet reliable |

A chart draws the latest 500 inspections (X̄-R) or 1,000 readings (I-MR) and says how many the period holds. Cp and Cpk
assume a stable process with roughly normal readings, so a chart with signals carries a warning. Statistics are rounded
to 9 significant figures.
