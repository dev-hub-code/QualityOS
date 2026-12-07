import { describe, expect, it } from "vitest";
import { heldStatusText, waitingFirst } from "./held-actions";

describe("held actions", () => {
  it("says what each came to", () => {
    expect(
      heldStatusText({ status: "WAITING", approval: "A-12", result: null }),
    ).toBe("Waiting for approval (A-12)");
    expect(
      heldStatusText({
        status: "DONE",
        approval: "A-12",
        result: "Issued credit note CN-3",
      }),
    ).toBe("Done: Issued credit note CN-3");
    expect(
      heldStatusText({
        status: "FAILED",
        approval: null,
        result: "Plan changed",
      }),
    ).toBe("Approved, but could not be done: Plan changed");
    expect(
      heldStatusText({ status: "REFUSED", approval: "A-1", result: null }),
    ).toBe("Refused (A-1)");
  });

  it("puts those waiting first, keeping the order otherwise", () => {
    const list = [
      { id: 1, status: "DONE" as const },
      { id: 2, status: "WAITING" as const },
      { id: 3, status: "REFUSED" as const },
    ];
    expect(waitingFirst(list).map(({ id }) => id)).toEqual([2, 1, 3]);
  });
});
