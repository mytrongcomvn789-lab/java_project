import { useRef, useState, type FormEvent } from 'react';
import { orderService, type PriceQuote } from '../../lib/orderService';
import PriceBreakdown from './PriceBreakdown';
import AddressPicker from '../addresses/AddressPicker';
import PackageForm from '../packages/PackageForm';
import PackageSummary from '../packages/PackageSummary';
import { ApiRequestError } from '../../lib/apiClient';
import type { Address } from '../../lib/addressService';
import { explainOrderError } from '../../lib/orderErrors';
import {
  EMPTY_PACKAGE_FORM,
  mapServerErrors,
  toPackageInput,
  type PackageFormValues,
} from '../../lib/packageService';
import {
  buildOrderRequest,
  hasOrderErrors,
  mapOrderServerErrors,
  validateOrderForm,
  type OrderFormErrors,
  type OrderRequestBody,
} from '../../lib/orderForm';

export interface OrderFormInitial {
  pkg: PackageFormValues;
}

interface Props {
  initial?: OrderFormInitial;
  // Khi sửa đơn: nơi lấy hàng và người nhận hiện tại (đơn chỉ lưu bản chụp, nên khách phải chọn lại địa chỉ để lưu).
  currentPickup?: { name: string; phone: string; addressLine: string } | null;
  currentRecipient?: { name: string; phone: string; addressLine: string };
  submitLabel: string;
  // Ném lỗi (ApiRequestError) nếu thất bại; thành công thì tự chuyển trang.
  onSubmit: (body: OrderRequestBody) => Promise<void>;
  onCancel?: () => void;
  // Chỉ có khi SỬA đơn: nút "Tải lại đơn" khi gặp lỗi phiên bản/trạng thái.
  onReload?: () => void;
}

// Biểu mẫu đơn dùng chung cho TẠO và SỬA: địa chỉ lấy hàng + địa chỉ giao hàng + gói hàng,
// sau đó bước xem tóm tắt trước khi gửi. Khách không chọn trạm: hệ thống gợi ý, điều phối viên chọn khi duyệt.
export default function OrderForm({
  initial,
  currentPickup,
  currentRecipient,
  submitLabel,
  onSubmit,
  onCancel,
  onReload,
}: Props) {
  const [pickupAddress, setPickupAddress] = useState<Address | null>(null);
  const [address, setAddress] = useState<Address | null>(null);
  const [pkg, setPkg] = useState<PackageFormValues>(initial?.pkg ?? EMPTY_PACKAGE_FORM);
  const [step, setStep] = useState<'edit' | 'review'>('edit');
  const [errors, setErrors] = useState<OrderFormErrors>({ pkg: {} });
  const [formError, setFormError] = useState('');
  const [mustReload, setMustReload] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [quoting, setQuoting] = useState(false);
  const [quote, setQuote] = useState<PriceQuote | null>(null);

  const values = { pickupAddressId: pickupAddress?.id ?? null, addressId: address?.id ?? null, pkg };
  const formRef = useRef<HTMLFormElement>(null);

  // Đưa người dùng tới mục lỗi đầu tiên thay vì chỉ báo chung ở cuối trang.
  function focusFirstError() {
    requestAnimationFrame(() => {
      const first = formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"], [role="alert"]');
      if (!first) return;
      first.scrollIntoView({ behavior: 'smooth', block: 'center' });
      if (first.matches('input, select, textarea')) first.focus({ preventScroll: true });
    });
  }

  async function goReview(e: FormEvent) {
    e.preventDefault();
    const found = validateOrderForm(values);
    setErrors(found);
    setFormError('');
    if (hasOrderErrors(found)) {
      setFormError('Vui lòng kiểm tra lại các mục báo lỗi.');
      focusFirstError();
      return;
    }
    setQuoting(true);
    try {
      setQuote(await orderService.quote(buildOrderRequest(values)));
      setStep('review');
    } catch (err) {
      setFormError(err instanceof Error ? err.message : 'Không tính được phí dự kiến. Vui lòng thử lại.');
    } finally {
      setQuoting(false);
    }
  }

  async function confirm() {
    if (submitting || mustReload) return;
    setSubmitting(true);
    setFormError('');
    try {
      await onSubmit(buildOrderRequest(values));
    } catch (err) {
      const api = err instanceof ApiRequestError ? err : null;
      const fieldErrors = {
        ...mapOrderServerErrors(api?.errors),
        pkg: mapServerErrors(api?.errors),
      };
      setErrors(fieldErrors);
      if (onReload) {
        const info = explainOrderError(err);
        setFormError(info.message);
        setMustReload(info.mustReload);
      } else {
        setFormError(
          (err instanceof Error ? err.message : 'Không gửi được yêu cầu, vui lòng thử lại.') +
            (api?.status ? '' : ' Bạn có thể gửi lại, hệ thống sẽ không tạo đơn trùng.'),
        );
      }
      if (hasOrderErrors(fieldErrors)) {
        setStep('edit');
        focusFirstError();
      }
    } finally {
      setSubmitting(false);
    }
  }

    if (step === 'review') {
    return (
      <div className="customer-area">
        <section className="card customer-panel" aria-label="Xác nhận yêu cầu giao hàng">
          <h3>Kiểm tra lại trước khi gửi</h3>
          <p>
            <strong>Lấy hàng tại:</strong> {pickupAddress?.recipientName} · {pickupAddress?.phone}
            <br />
            {pickupAddress?.addressLine}
          </p>
          <p>
            <strong>Giao hàng cho:</strong> {address?.recipientName} · {address?.phone}
            <br />
            {address?.addressLine}
          </p>
          <p className="muted">
            Trạm gửi và trạm nhận do hệ thống gợi ý, điều phối viên sẽ xác nhận khi duyệt đơn.
          </p>
        </section>
        <PackageSummary value={toPackageInput(pkg)} />
        {quote && <PriceBreakdown quote={quote} />}
        {formError && (
          <div role="alert" className="customer-error">
            {formError}
          </div>
        )}
        <div className="customer-actions">
          <button
            type="button"
            className="customer-primary"
            disabled={submitting || mustReload || !quote}
            onClick={() => void confirm()}
          >
            {submitting ? 'Đang gửi…' : submitLabel}
          </button>
          <button
            type="button"
            disabled={submitting}
            onClick={() => {
              setStep('edit');
              setFormError('');
            }}
          >
            Quay lại chỉnh sửa
          </button>
          {mustReload && onReload && (
            <button type="button" onClick={onReload}>
              Tải lại đơn
            </button>
          )}
        </div>
      </div>
    );
  }
    return (
    <form ref={formRef} className="customer-area" onSubmit={(event) => { void goReview(event); }} noValidate>
      <AddressPicker
        value={pickupAddress?.id ?? null}
        onChange={setPickupAddress}
        title="Địa chỉ lấy hàng"
        description="Nơi nhân viên sẽ đến lấy kiện hàng. Chọn từ sổ địa chỉ của bạn."
        inputName="pickupAddress"
      />
      {currentPickup && (
        <p className="muted">
          Nơi lấy hàng hiện tại của đơn: {currentPickup.name} · {currentPickup.phone} ·{' '}
          {currentPickup.addressLine}. Hãy chọn lại địa chỉ để lưu thay đổi.
        </p>
      )}
      {errors.pickup && (
        <p role="alert" className="customer-error">
          {errors.pickup}
        </p>
      )}

      <AddressPicker
        value={address?.id ?? null}
        onChange={setAddress}
        title="Thông tin người nhận"
        description="Thông tin người nhận và nơi giao kiện hàng. Chọn từ sổ địa chỉ của bạn."
        inputName="deliveryAddress"
      />
      {currentRecipient && (
        <p className="muted">
          Người nhận hiện tại của đơn: {currentRecipient.name} · {currentRecipient.phone} ·{' '}
          {currentRecipient.addressLine}. Hãy chọn lại địa chỉ để lưu thay đổi.
        </p>
      )}
      {errors.address && (
        <p role="alert" className="customer-error">
          {errors.address}
        </p>
      )}

      <div className="card customer-panel">
        <PackageForm value={pkg} onChange={setPkg} errors={errors.pkg} idPrefix="order-pkg" />
      </div>

      {formError && (
        <div role="alert" className="customer-error">
          {formError}
        </div>
      )}
      <p className="muted">
        Bước tiếp theo: hệ thống tính phí giao dự kiến để bạn xem lại trước khi gửi. Đơn chưa được gửi ở bước này.
      </p>
      <div className="customer-actions">
        <button type="submit" className="customer-primary" disabled={quoting}>
          {quoting ? 'Đang tính phí…' : 'Xem giá và kiểm tra đơn'}
        </button>
        {onCancel && (
          <button type="button" onClick={onCancel}>
            Hủy chỉnh sửa
          </button>
        )}
      </div>
    </form>
  );
}
