// Màn tạo đơn (FR-04): kiểm tra form và dựng yêu cầu gửi lên POST /v1/orders.
// Tên trường khớp OrderRequest ở backend: pickupAddressId, recipientAddressId, package.
// Khách không chọn trạm: hệ thống gợi ý, điều phối viên chọn khi duyệt.
import {
  toPackageInput,
  validatePackageForm,
  type PackageFormErrors,
  type PackageFormValues,
  type PackageInput,
} from './packageService';

export interface OrderFormValues {
  pickupAddressId: string | null; // nơi lấy hàng
  addressId: string | null; // nơi giao hàng (người nhận)
  pkg: PackageFormValues;
}

export interface OrderFormErrors {
  pickup?: string;
  address?: string;
  pkg: PackageFormErrors;
}

export interface OrderRequestBody {
  pickupAddressId: string;
  recipientAddressId: string;
  package: PackageInput;
}

export function validateOrderForm(v: OrderFormValues): OrderFormErrors {
  const e: OrderFormErrors = { pkg: validatePackageForm(v.pkg) };
  if (!v.pickupAddressId) e.pickup = 'Cần chọn địa chỉ lấy hàng';
  if (!v.addressId) e.address = 'Cần chọn địa chỉ giao hàng (người nhận)';
  return e;
}

export function hasOrderErrors(e: OrderFormErrors): boolean {
  return !!(e.address || e.pickup || Object.keys(e.pkg).length);
}

// Chỉ gọi sau khi validateOrderForm không còn lỗi.
export function buildOrderRequest(v: OrderFormValues): OrderRequestBody {
  return {
    pickupAddressId: v.pickupAddressId as string,
    recipientAddressId: v.addressId as string,
    package: toPackageInput(v.pkg),
  };
}

// Idempotency-Key: 1-100 ký tự chữ, số, . _ : - (IdempotencyKeys ở backend). UUID thỏa điều kiện.
export function newIdempotencyKey(): string {
  return typeof crypto !== 'undefined' && 'randomUUID' in crypto
    ? crypto.randomUUID()
    : `k-${Date.now()}-${Math.random().toString(16).slice(2)}`;
}

// Lỗi từng trường do server trả (field có thể là "package.weightGrams", "pickupAddressId"...) về lỗi cấp đơn.
export function mapOrderServerErrors(
  errors: { field: string; message: string }[] | undefined,
): Pick<OrderFormErrors, 'address' | 'pickup'> {
  const out: Pick<OrderFormErrors, 'address' | 'pickup'> = {};
  for (const { field, message } of errors ?? []) {
    if (field === 'recipientAddressId' && !out.address) out.address = message;
    if (field === 'pickupAddressId' && !out.pickup) out.pickup = message;
  }
  return out;
}
