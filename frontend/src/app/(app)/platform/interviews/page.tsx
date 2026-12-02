"use client";

import { MyInterviews, OpeningsIHireFor } from "@/components/platform/recruitment-parts";
import { PageHeader } from "@/components/records/parts";

export default function InterviewsPage() {
  return (
    <div className="max-w-4xl space-y-6">
      <PageHeader title="My interviews" subtitle="Candidates you are asked to interview. Give your scorecard before you see the others'." />
      <MyInterviews />
      <OpeningsIHireFor />
    </div>
  );
}
