/** Nhãn đỏ cho trạm nằm trong vùng cấm bay; ward undefined = trạm không bị cấm, không hiện gì. */
export default function NoFlyBadge({ ward, name }: { ward: string | null | undefined; name?: string }) {
  if (ward === undefined || ward === null) return null;
  return (
    <span className="sm-pill as-no nf-badge" title="Trạm không dùng được để gửi hoặc nhận bằng drone">
      {name ? `${name}: ` : ""}Trong vùng cấm bay · {ward}
    </span>
  );
}
