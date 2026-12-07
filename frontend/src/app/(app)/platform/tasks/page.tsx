"use client";

import { useState } from "react";
import { TaskBoard } from "@/components/platform/task-board";
import { NewTaskDialog } from "@/components/platform/task-parts";
import { TASK_COLUMNS } from "@/components/platform/task-columns";
import { DataTable } from "@/components/records/data-table";
import { PageHeader } from "@/components/records/parts";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { usePermission } from "@/hooks/use-me";

const SELECT_CLASS =
  "h-9 rounded-xl border border-input bg-white/70 px-2 text-sm";

const VIEWS = [
  ["ALL", "All I can see"],
  ["MINE", "With me"],
  ["CREATED", "Started by me"],
] as const;

const CATEGORIES = [
  ["UNFINISHED", "Not finished"],
  ["", "Any state"],
  ["OPEN", "Not started"],
  ["ACTIVE", "In progress"],
  ["DONE", "Done"],
  ["CANCELLED", "Cancelled"],
] as const;

export default function TasksPage() {
  const creates = usePermission("CC_TASK_CREATE");
  const [view, setView] = useState("ALL");
  const [category, setCategory] = useState("UNFINISHED");
  const [adding, setAdding] = useState(false);
  const [layout, setLayout] = useState<"LIST" | "BOARD">("LIST");
  const filter = new URLSearchParams(
    Object.entries({ view, category }).filter(([, value]) => value),
  ).toString();
  return (
    <div className="space-y-6">
      <PageHeader
        title="Tasks"
        subtitle="Tasks you started or were given, and others your roles let you see."
      >
        <div className="flex gap-1" role="group" aria-label="Show as">
          <Button
            variant={layout === "LIST" ? "default" : "outline"}
            aria-pressed={layout === "LIST"}
            onClick={() => setLayout("LIST")}
          >
            List
          </Button>
          <Button
            variant={layout === "BOARD" ? "default" : "outline"}
            aria-pressed={layout === "BOARD"}
            onClick={() => setLayout("BOARD")}
          >
            Board
          </Button>
        </div>
        {creates && <Button onClick={() => setAdding(true)}>New task</Button>}
      </PageHeader>
      <div className="flex flex-wrap gap-4">
        <div className="space-y-1.5">
          <Label htmlFor="task-view">Show</Label>
          <select
            id="task-view"
            className={SELECT_CLASS}
            value={view}
            onChange={(event) => setView(event.target.value)}
          >
            {VIEWS.map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
        </div>
        {layout === "LIST" && (
          <div className="space-y-1.5">
            <Label htmlFor="task-category">State</Label>
            <select
              id="task-category"
              className={SELECT_CLASS}
              value={category}
              onChange={(event) => setCategory(event.target.value)}
            >
              {CATEGORIES.map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
        )}
      </div>
      {layout === "BOARD" ? (
        <TaskBoard view={view} />
      ) : (
        <DataTable
          path="/control-center/tasks"
          columns={TASK_COLUMNS}
          searchLabel="Search tasks"
          emptyMessage="No tasks here."
          filter={filter}
        />
      )}
      {adding && <NewTaskDialog onClose={() => setAdding(false)} />}
    </div>
  );
}
