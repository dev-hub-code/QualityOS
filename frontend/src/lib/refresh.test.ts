import { QueryClient, QueryObserver } from "@tanstack/react-query";
import { describe, expect, it } from "vitest";
import { refreshAfterChange } from "./refresh";

describe("refreshAfterChange", () => {
  it("does not keep an answer asked for before the change was saved", async () => {
    const client = new QueryClient();
    let saved = false;
    let answer: (value: string) => void = () => {};
    let calls = 0;
    const observer = new QueryObserver(client, {
      queryKey: ["/platform/operators?q=colleague"],
      queryFn: () => {
        calls += 1;
        // The first request is on its way before the save; it will answer as things were then.
        if (calls === 1) return new Promise<string>((resolve) => (answer = resolve));
        return Promise.resolve(saved ? "found" : "no match");
      },
    });
    const unsubscribe = observer.subscribe(() => {});

    saved = true;
    const refreshed = refreshAfterChange(client);
    answer("no match");
    await refreshed;

    expect(client.getQueryData(["/platform/operators?q=colleague"])).toBe("found");
    unsubscribe();
  });
});
