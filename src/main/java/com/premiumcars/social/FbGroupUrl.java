package com.premiumcars.social;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.premiumcars.common.BadRequestException;

/** Validation and normalisation of a Facebook group's link. */
final class FbGroupUrl {

    static final int MAX_LENGTH = 500;

    private static final Pattern GROUP = Pattern.compile(
            "^https://(?:www\\.|m\\.|web\\.)?facebook\\.com/groups/([^\\s?#]+)/?(?:[?#]\\S*)?$",
            Pattern.CASE_INSENSITIVE);

    private FbGroupUrl() {
    }

    /** {@code https://www.facebook.com/groups/{rest}} without query, fragment or trailing slash. */
    static String normalise(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("The group link is required");
        }
        String url = raw.trim();
        if (url.length() > MAX_LENGTH) {
            throw new BadRequestException("The group link is too long");
        }
        Matcher m = GROUP.matcher(url);
        if (!m.matches()) {
            throw new BadRequestException("The link must look like https://www.facebook.com/groups/...");
        }
        String rest = m.group(1);
        while (rest.endsWith("/")) {
            rest = rest.substring(0, rest.length() - 1);
        }
        if (rest.isEmpty()) {
            throw new BadRequestException("The link must name a group");
        }
        return "https://www.facebook.com/groups/" + rest;
    }
}
