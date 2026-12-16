package com.premiumcars.finance;

/**
 * The paid ad channel an expense category is spent on, set against the inquiries that came from it (the inquiry
 * report's classification by utm_source, {@code InquiryRepository.countByAdChannel}); stored as its {@code name()}.
 */
public enum AdChannel {
    FACEBOOK,
    GOOGLE
}
