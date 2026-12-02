package com.smartdrone.application.pricing;

/** VND nguyên, khoảng cách đường chim bay; không phải yêu cầu thanh toán. */
public record PriceQuote(String tier, double distanceKm, long baseFee, long categoryFee,
                         long distanceFee, long totalFee, long perKmFee, long policyRevision,
                         boolean approximate) { }
