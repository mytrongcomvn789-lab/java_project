import { useEffect, useMemo, useState } from "react";
import { stationService, type Station } from "./stationService";

/** Các trạm đang nằm trong vùng cấm bay, tra theo id hoặc theo tên trạm. Tải lỗi thì coi như không có. */
export function useNoFlyStations(refreshKey?: unknown) {
  const [stations, setStations] = useState<Station[]>([]);
  useEffect(() => {
    let active = true;
    stationService
      .list()
      .then((list) => active && setStations(list.filter((s) => s.inNoFlyZone)))
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, [refreshKey]);
  return useMemo(
    () => ({
      byId: new Map(stations.map((s) => [s.id, s.noFlyWard ?? ""])),
      byName: new Map(stations.map((s) => [s.name, s.noFlyWard ?? ""])),
    }),
    [stations],
  );
}
