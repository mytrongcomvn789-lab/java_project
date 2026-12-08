package com.smartdrone.application.pricing;

/** VND nguyên, khoảng cách đường chim bay; không phải yêu cầu thanh toán. */
public record PriceQuote(String tier, double distanceKm, long baseFee, long categoryFee,
                         long distanceFee, long totalFee, long perKmFee, long policyRevision,
                         boolean approximate, String pickupStationName, String dropoffStationName) {
    /** Constructor rút gọn khi không có thông tin quãng đường chi tiết. */
    public PriceQuote(String tier, double distanceKm, long baseFee, long categoryFee,
                      long distanceFee, long totalFee, long perKmFee, long policyRevision,
                      boolean approximate) {
        this(tier, distanceKm, baseFee, categoryFee, distanceFee, totalFee, perKmFee,
                policyRevision, approximate, null, null);
    }
}
