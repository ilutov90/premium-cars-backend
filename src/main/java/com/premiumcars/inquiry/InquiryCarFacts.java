package com.premiumcars.inquiry;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.FuelType;

/**
 * What an inquiry asked about, kept with it for statistics ({@code inquiry.car_*}, 053): the car's make, model, year,
 * fuel and engine as they were when the inquiry came ({@link Kind#CAR}), or the make, model and "from" year the
 * customer chose in the general form ({@link Kind#SEARCH}: no fuel or engine).
 */
public record InquiryCarFacts(Kind kind, String make, String model, Integer year, FuelType fuel, Integer engineCc,
                              String engine, Integer powerHp) {

    /** {@code UNKNOWN}: an older inquiry whose car is gone and whose message is not the general form's. */
    public enum Kind { CAR, SEARCH, UNKNOWN }

    static final InquiryCarFacts UNKNOWN = new InquiryCarFacts(Kind.UNKNOWN, null, null, null, null, null, null, null);
    private static final InquiryCarFacts EMPTY_SEARCH = new InquiryCarFacts(Kind.SEARCH, null, null, null, null, null,
            null, null);

    private static final String PREFIX = "Търся:";
    /** The general form sent with nothing chosen: "Търся кола (без избрани марка, модел и година)." */
    private static final String NOTHING_CHOSEN = "Търся кола";
    private static final Pattern YEAR_FROM = Pattern.compile("(?:^|,?\\s+)от (\\d{4}) г\\.?\\s*$");
    private static final int MAX_NAME = 100;

    public static InquiryCarFacts ofCar(CarSpecs specs) {
        return new InquiryCarFacts(Kind.CAR, specs.make(), specs.model(), specs.year(), specs.fuelType(),
                specs.engineCc(), specs.engine(), specs.powerHp());
    }

    /** The general form's choices; a make typed in another case takes the catalog's spelling. */
    public static InquiryCarFacts ofSearch(String make, String model, Integer year, List<String> knownMakes) {
        String m = clean(make);
        if (m != null) {
            for (String known : knownMakes) {
                if (known.equalsIgnoreCase(m)) {
                    m = known;
                    break;
                }
            }
        }
        return new InquiryCarFacts(Kind.SEARCH, m, clean(model), year, null, null, null, null);
    }

    /**
     * The general form's message as the site writes it, "Търся: Kia Sportage, от 2021 г." (make, model and year each
     * optional): the make is the longest known make the text starts with (in the catalog's spelling), else its first
     * word, the model the rest.
     * Any other message is {@link #UNKNOWN}.
     */
    public static InquiryCarFacts fromMessage(String message, List<String> knownMakes) {
        if (message != null && message.startsWith(NOTHING_CHOSEN)) {
            return EMPTY_SEARCH;
        }
        if (message == null || !message.startsWith(PREFIX)) {
            return UNKNOWN;
        }
        String text = message.substring(PREFIX.length()).strip();
        int line = text.indexOf('\n');
        if (line >= 0) {
            text = text.substring(0, line).strip();
        }
        Integer year = null;
        Matcher y = YEAR_FROM.matcher(text);
        if (y.find()) {
            year = Integer.valueOf(y.group(1));
            text = text.substring(0, y.start()).strip();
        }
        if (text.isEmpty()) {
            return year == null ? EMPTY_SEARCH : new InquiryCarFacts(Kind.SEARCH, null, null, year, null, null, null,
                    null);
        }
        String lower = text.toLowerCase(Locale.ROOT);
        String make = knownMakes.stream()
                .filter(k -> !k.isBlank())
                .sorted(Comparator.comparingInt(String::length).reversed())
                .filter(k -> {
                    String kl = k.toLowerCase(Locale.ROOT);
                    return lower.equals(kl) || lower.startsWith(kl + " ");
                })
                .findFirst()
                .orElse(null);
        String model;
        if (make != null) {
            model = text.substring(make.length());
        } else {
            int space = text.indexOf(' ');
            make = space < 0 ? text : text.substring(0, space);
            model = space < 0 ? null : text.substring(space);
        }
        return new InquiryCarFacts(Kind.SEARCH, clean(make), clean(model), year, null, null, null, null);
    }

    private static String clean(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.strip();
        return t.length() > MAX_NAME ? t.substring(0, MAX_NAME) : t;
    }
}
