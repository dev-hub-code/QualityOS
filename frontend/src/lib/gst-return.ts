/** The month a GST return is usually filed for: the one before today's. "2026-12-07" gives "2026-11". */
export function returnMonth(today: string): string {
  const [year, month] = today.split("-").map(Number);
  return month === 1 ? `${year - 1}-12` : `${year}-${String(month - 1).padStart(2, "0")}`;
}

export const gstReturnPath = (month: string) =>
  `/api/v1/platform/invoices/gst-return?month=${encodeURIComponent(month)}`;
