import { describe, expect, it } from "vitest";
import { columnOf, DEAL_STATUSES, pipelineColumns, stepsByStatus } from "./pipelines";
import type { PipelineStage } from "./types";

const stage = (id: string, status: string, name: string, position: number, active = true): PipelineStage => ({
  id,
  pipeline: "OPPORTUNITY",
  status,
  name,
  position,
  active,
  version: 0,
  records: 0,
});

describe("pipeline boards", () => {
  const stages = [
    stage("p2", "NEGOTIATION", "Procurement", 2),
    stage("p1", "NEGOTIATION", "Legal", 1),
    stage("off", "NEGOTIATION", "Old", 3, false),
  ];

  it("gives a status with steps a column for each active step, in order, and one without steps a single column", () => {
    const columns = pipelineColumns(DEAL_STATUSES, stages);
    expect(columns.map(({ label }) => label)).toEqual(["Prospecting", "Demo", "Proposal", "Legal", "Procurement"]);
    expect(columns.at(-1)).toMatchObject({ status: "NEGOTIATION", stageId: "p2", statusLabel: "Negotiation" });
  });

  it("puts a card in its step's column, or its status's", () => {
    const columns = pipelineColumns(DEAL_STATUSES, stages);
    expect(columnOf(columns, { status: "NEGOTIATION", stageId: "p2" })?.label).toBe("Procurement");
    expect(columnOf(columns, { status: "DEMO", stageId: null })?.label).toBe("Demo");
    // A step not shown (switched off meanwhile) falls back to its status's first column.
    expect(columnOf(columns, { status: "NEGOTIATION", stageId: "off" })?.label).toBe("Legal");
  });

  it("lists every status's steps for the settings, switched-off ones included", () => {
    const byStatus = stepsByStatus(DEAL_STATUSES, stages);
    expect(byStatus.find(({ status }) => status === "NEGOTIATION")?.steps.map(({ name }) => name)).toEqual([
      "Legal",
      "Procurement",
      "Old",
    ]);
    expect(byStatus.find(({ status }) => status === "DEMO")?.steps).toEqual([]);
  });
});
