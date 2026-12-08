import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import {
  stationService,
  type Station,
  type StationChargers,
  type StationStatus,
} from "../../lib/stationService";
import {
  formatSlotTime,
  scheduleService,
  toMillis,
  todayInVietnam,
  type AvailabilitySlot,
  type StationAvailability,
} from "../../lib/scheduleService";
import { useAuth } from "../auth/AuthContext";
import ChargerIcon from "./ChargerIcon";
import "./chargers.css";

const STATUS_LABELS: Record<StationStatus, string> = {
  ACTIVE: "Đang hoạt động",
  MAINTENANCE: "Đang bảo trì",
  INACTIVE: "Ngừng hoạt động",
};

// FR-07: nhân viên trạm xem trạm có sẵn sàng nhận lịch giao hay không, theo từng khung giờ trong ngày.
export default function StationAvailabilityPage() {
  const { user } = useAuth();
  const isOperator = user?.role === "STATION_OPERATOR";
  const [chargers, setChargers] = useState<StationChargers | null>(null);
  const [stations, setStations] = useState<Station[] | null>(null);
  const [stationId, setStationId] = useState("");
  const [date, setDate] = useState(todayInVietnam());
  const [data, setData] = useState<StationAvailability | null>(null);
  const [loadError, setLoadError] = useState("");
  const [loading, setLoading] = useState(false);
  const [revision, setRevision] = useState(0);

  // Danh sách trạm lấy từ /v1/stations (mọi vai trò xem được); trạm ngoài phạm vi sẽ bị backend trả 404 ở bước sau.
  useEffect(() => {
    let active = true;
    stationService
      .list()
      .then((list) => {
        if (!active) return;
        setStations(list);
        setStationId((current) => current || list[0]?.id || "");
      })
      .catch((error) => {
        if (active)
          setLoadError(error instanceof Error ? error.message : "Không thể tải danh sách trạm.");
      });
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!stationId || !date) return;
    let active = true;
    setLoading(true);
    setLoadError("");
    setData(null);
    scheduleService
      .availability(stationId, date)
      .then((value) => {
        if (active) setData(value);
      })
      .catch((error) => {
        if (active)
          setLoadError(
            error instanceof Error
              ? error.message
              : "Không thể tải tình trạng sẵn sàng của trạm.",
          );
      })
      .finally(() => {
        if (active) setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [stationId, date, revision]);

  // Nhân viên trạm xem thêm tình trạng thiết bị sạc của trạm đang chọn (lỗi thì bỏ qua, không chặn trang).
  useEffect(() => {
    setChargers(null);
    if (!isOperator || !stationId) return;
    const controller = new AbortController();
    stationService
      .chargers(stationId, controller.signal)
      .then(setChargers)
      .catch(() => undefined);
    return () => controller.abort();
  }, [isOperator, stationId, revision]);

  const selected = stations?.find((s) => s.id === stationId);
  const bookable = data?.slots.filter((s) => s.bookable).length ?? 0;
  const nowMs = Date.now();
  const kindOf = (slot: AvailabilitySlot): "now" | "past" | "open" | "full" | "closed" => {
    if (toMillis(slot.slotEnd) <= nowMs) return "past";
    if (toMillis(slot.slotStart) <= nowMs) return "now";
    if (slot.bookable) return "open";
    return slot.free === 0 ? "full" : "closed";
  };
  const slotsOf = data?.slots ?? [];
  const current = slotsOf.find((s) => kindOf(s) === "now");
  const upcoming = slotsOf.filter((s) => ["open", "full"].includes(kindOf(s)));
  const fullCount = upcoming.filter((s) => kindOf(s) === "full").length;
  // 48 khung giờ gom theo buổi (giờ Việt Nam lấy từ nhãn HH:MM).
  const PARTS = [
    { label: "Rạng sáng", from: 0, to: 6 },
    { label: "Sáng", from: 6, to: 12 },
    { label: "Chiều", from: 12, to: 18 },
    { label: "Tối", from: 18, to: 24 },
  ];
  const hourOf = (slot: AvailabilitySlot) => Number(formatSlotTime(slot.slotStart).slice(0, 2));
  const KIND_TEXT = { now: "Đang diễn ra", past: "Đã qua", closed: "Ngoài thời gian đặt lịch", full: "Đã đầy", open: "Còn chỗ" };

  return (
    <div className="ch cx">
      <header className="cx-head">
        <div>
          <h1>Tình trạng sẵn sàng</h1>
          <p>Chỗ còn trống của trạm theo từng khung giờ trong ngày (giờ Việt Nam)</p>
        </div>
      </header>

      <section className="ch-card av-toolbar" aria-label="Chọn trạm và ngày">
        <div className="ch-field">
          <label htmlFor="availability-station">Trạm</label>
          <select id="availability-station" value={stationId} onChange={(event) => setStationId(event.target.value)}>
            {(stations ?? []).map((station) => <option key={station.id} value={station.id}>{station.name}</option>)}
          </select>
        </div>
        <div className="ch-field">
          <label htmlFor="availability-date">Ngày</label>
          <input id="availability-date" type="date" value={date} onChange={(event) => setDate(event.target.value)} />
        </div>
        <button type="button" className="ch-btn ghost" disabled={loading} onClick={() => setRevision((value) => value + 1)}>
          {loading ? "Đang tải…" : "Tải lại"}
        </button>
      </section>

      {loadError ? (
        <div className="ch-alert" role="alert">
          {loadError} Bạn chỉ xem được trạm đã được phân công; nếu danh sách trống, hãy nhờ quản trị viên gán trạm.
        </div>
      ) : stations !== null && stations.length === 0 ? (
        <p className="ch-muted">Hệ thống chưa có trạm nào.</p>
      ) : !data ? (
        <p className="ch-muted ch-pad">Đang tải tình trạng sẵn sàng…</p>
      ) : (
        <>
          <div className="sm-stats">
            <div className={`sm-stat ${data.stationStatus === "ACTIVE" ? "ok" : "bad"}`}>
              <strong>{STATUS_LABELS[data.stationStatus as StationStatus] ?? data.stationStatus}</strong>
              <span>{data.stationName}{selected?.address ? ` · ${selected.address}` : ""}</span>
            </div>
            <div className="sm-stat"><strong>{data.capacity}</strong><span>chỗ mỗi khung {data.slotMinutes} phút</span></div>
            <div className="sm-stat ok"><strong>{bookable} / {data.slots.length}</strong><span>khung còn đặt lịch được</span></div>
            <div className={`sm-stat ${fullCount ? "bad" : ""}`}><strong>{fullCount}</strong><span>khung đã đầy</span></div>
            {current && (
              <div className="sm-stat"><strong>{current.used} / {data.capacity}</strong><span>khung hiện tại {formatSlotTime(current.slotStart)} – {formatSlotTime(current.slotEnd)}</span></div>
            )}
          </div>
          {data.stationStatus !== "ACTIVE" && (
            <div className="ch-alert" role="alert">Trạm không ở trạng thái hoạt động nên không nhận lịch giao mới.</div>
          )}

          {isOperator && chargers && (
            <section className="ch-card av-chargers">
              <div>
                <h2>Thiết bị sạc</h2>
                <p className="ch-muted">
                  {chargers.summary.full} đầy · {chargers.summary.charging} đang sạc · {chargers.summary.empty} trống · {chargers.summary.maintenance} bảo trì.
                  Số thiết bị sạc quyết định trạm nhận được bao nhiêu drone cùng lúc.
                </p>
              </div>
              <div className="charger-mini">
                {chargers.chargers.map((c) => <ChargerIcon key={c.id} code={c.code} state={c.state} percent={c.batteryPercent} size={34} />)}
              </div>
              <Link className="ch-btn ghost" to={`/stations/${stationId}/chargers`}>Chi tiết sạc và drone</Link>
            </section>
          )}

          <section className="ch-card" aria-label="Khung giờ trong ngày">
            <div className="av-head">
              <h2>Khung giờ trong ngày</h2>
              <ul className="av-legend" aria-label="Chú giải">
                <li><i className="open" /> Còn chỗ</li>
                <li><i className="full" /> Đã đầy</li>
                <li><i className="now" /> Đang diễn ra</li>
                <li><i className="past" /> Đã qua / ngoài giờ đặt</li>
              </ul>
            </div>
            {data.slots.length === 0 ? (
              <p className="ch-muted">Không có khung giờ nào trong ngày này.</p>
            ) : (
              <div className="av-parts">
                {PARTS.map((part) => {
                  const list = slotsOf.filter((s) => hourOf(s) >= part.from && hourOf(s) < part.to);
                  if (!list.length) return null;
                  return (
                    <div key={part.label} className="av-part">
                      <span className="slot-part">{part.label}</span>
                      <div className="av-cells">
                        {list.map((slot) => {
                          const kind = kindOf(slot);
                          const pct = data.capacity ? Math.round((slot.used / data.capacity) * 100) : 0;
                          return (
                            <div key={String(slot.slotStart)} className={`av-cell ${kind}`}
                              title={`${formatSlotTime(slot.slotStart)} – ${formatSlotTime(slot.slotEnd)} · đã giữ ${slot.used}/${data.capacity} · ${KIND_TEXT[kind]}`}>
                              <strong>{formatSlotTime(slot.slotStart)}</strong>
                              <span className="av-fill"><span style={{ width: `${pct}%` }} /></span>
                              <small>{kind === "open" || kind === "now" ? `trống ${slot.free}` : kind === "full" ? "đầy" : "—"}</small>
                            </div>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        </>
      )}
    </div>
  );
}
