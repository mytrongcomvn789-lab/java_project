import { useId, useState } from "react";
import type { Station } from "../../lib/stationService";

interface Props {
  label: string;
  stations: Station[];
  value: string; // id trạm đã chọn, "" = chưa chọn
  onChange: (id: string) => void;
}

/** Bỏ dấu tiếng Việt để tìm "tan dinh" cũng ra "Tân Định". */
export const fold = (s: string) =>
  s.normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "D").toLowerCase();

const MAX_OPTIONS = 30;

/** Ô chọn trạm có tìm kiếm. */
export default function StationPicker({ label, stations, value, onChange }: Props) {
  const listId = useId();
  const [query, setQuery] = useState("");
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const chosen = stations.find((s) => s.id === value);
  const q = fold(query.trim());
  const options = stations.filter((s) => !q || fold(s.name).includes(q)).slice(0, MAX_OPTIONS);

  function choose(s: Station) {
    onChange(s.id);
    setQuery("");
    setOpen(false);
  }

  return (
    <div className="as-picker">
      <input
        role="combobox"
        aria-label={label}
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={open && options[active] ? `${listId}-${active}` : undefined}
        placeholder={`${label}…`}
        value={open ? query : chosen?.name ?? ""}
        onFocus={() => { setOpen(true); setQuery(""); setActive(0); }}
        onBlur={() => setOpen(false)}
        onChange={(e) => { setQuery(e.target.value); setOpen(true); setActive(0); }}
        onKeyDown={(e) => {
          if (e.key === "ArrowDown" || e.key === "ArrowUp") {
            e.preventDefault();
            setOpen(true);
            setActive((i) => Math.max(0, Math.min(options.length - 1, i + (e.key === "ArrowDown" ? 1 : -1))));
          } else if (e.key === "Enter" && open) {
            e.preventDefault();
            if (options[active]) choose(options[active]);
          } else if (e.key === "Escape") {
            setOpen(false);
          }
        }}
      />
      {open && (
        <ul className="as-options" id={listId} role="listbox" data-lenis-prevent>
          {options.length === 0 && <li className="ch-muted">Không có trạm khớp.</li>}
          {options.map((s, i) => (
            <li key={s.id} id={`${listId}-${i}`} role="option" aria-selected={s.id === value}
              className={i === active ? "on" : ""}
              onMouseDown={(e) => { e.preventDefault(); choose(s); }}>
              {s.name}{s.inNoFlyZone ? <small> · trong vùng cấm</small> : null}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
