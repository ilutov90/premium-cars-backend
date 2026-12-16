package com.premiumcars.finance;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** The profit an agreed order's car is expected to have brought. */
final class OrderProfits {

    private OrderProfits() {
    }

    /**
     * The car's markup in its kept price breakdown plus what the customer agreed to pay above the site's price (below
     * it: less); each part only when known, null when neither is.
     *
     * @param markupEur the price breakdown's profit / markup part (null: the car is gone or was priced by hand)
     * @param agreedEur the order's agreed price
     * @param sitePrice the site's final price kept in the order's snapshot
     */
    static BigDecimal suggested(BigDecimal markupEur, BigDecimal agreedEur, BigDecimal sitePrice) {
        BigDecimal difference = agreedEur != null && sitePrice != null ? agreedEur.subtract(sitePrice) : null;
        if (markupEur == null && difference == null) {
            return null;
        }
        BigDecimal sum = (markupEur == null ? BigDecimal.ZERO : markupEur)
                .add(difference == null ? BigDecimal.ZERO : difference);
        return sum.setScale(2, RoundingMode.HALF_UP);
    }
}
