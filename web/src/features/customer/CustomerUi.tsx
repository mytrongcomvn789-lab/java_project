// Thành phần giao diện dùng chung cho các trang khách hàng. Kiểu dáng nằm trong customer-home.css (lớp .ch-*).
import {
  TRACK_STEPS,
  ddmmyyyy,
  hhmm,
  nextHint,
  toneOf,
  type PickupMethod,
} from "../../lib/customerOrder";
import type { DispatchView } from "../../lib/dispatchService";
import type { Tracking } from "../../lib/trackingService";
import "../home/customer-home.css";

export function StatusPill({ status, label }: { status: string; label: string }) {
  return <span className={`ch-pill ch-pill-${toneOf(status)}`}>{label}</span>;
}

interface StepsProps {
  status: string;
  statusLabel: string;
  createdAt: string;
  tracking: Tracking;
  dispatch: DispatchView | null;
  pickupMethod?: PickupMethod;
}

/** Các mốc hành trình của đơn: mốc đã qua có giờ, mốc hiện tại màu cam, mốc kế tiếp có gợi ý. */
export function TrackSteps({ status, statusLabel, createdAt, tracking, dispatch, pickupMethod }: StepsProps) {
  const reachedAt = (s: string) =>
    [...tracking.timeline].reverse().find((t) => t.toStatus === s)?.occurredAt ?? null;
  const currentIdx = TRACK_STEPS.findIndex((s) => s.status === status);
  const lastReached = Math.max(currentIdx, ...TRACK_STEPS.map((s, i) => (reachedAt(s.status) ? i : -1)));
  const offFlow = currentIdx < 0; // thất bại, hoàn hàng, bị từ chối, đã hủy
  // Lý do khách được xem (từ chối / thất bại) nằm ở mốc cuối của dòng thời gian.
  const reason = offFlow ? [...tracking.timeline].reverse().find((t) => t.reason)?.reason ?? null : null;

  return (
    <ol className="ch-steps">
      {TRACK_STEPS.map((s, i) => {
        const at = reachedAt(s.status) ?? (i === 0 ? createdAt : null);
        const state = i < lastReached ? "done" : i === lastReached && !offFlow ? "now" : i <= lastReached ? "done" : "todo";
        return (
          <li key={s.status} className={`ch-step ${state}`}>
            <span className="ch-dot" aria-hidden="true" />
            <div>
              <strong>{s.label}</strong>
              <small>
                {at
                  ? `${hhmm(at)} · ${ddmmyyyy(at)}`
                  : state === "todo" && i === lastReached + 1
                    ? nextHint(s.status, tracking, dispatch, pickupMethod)
                    : ""}
              </small>
            </div>
          </li>
        );
      })}
      {offFlow && (
        <li className="ch-step bad">
          <span className="ch-dot" aria-hidden="true" />
          <div>
            <strong>{statusLabel}</strong>
            <small>{reason ?? "Xem chi tiết để biết thêm."}</small>
          </div>
        </li>
      )}
    </ol>
  );
}
