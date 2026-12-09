package com.premiumcars.pricing;

import java.text.Normalizer;
import java.util.Locale;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A make, or one of its models, whose cars pay the formula's extra sea freight. Names as the source's menu has them;
 * matched without case, accents, spaces or dashes.
 *
 * @param brandCode the source menu's make code (for the admin panel), may be null
 * @param make      the make
 * @param model     the model; null = every model of the make
 */
public record ExtraSeaModel(@Size(max = 40) String brandCode, @NotBlank @Size(max = 100) String make,
                            @Size(max = 100) String model) {

    public ExtraSeaModel {
        brandCode = blankToNull(brandCode);
        make = make == null ? null : make.trim();
        model = blankToNull(model);
    }

    /** Whether a car of this make and model is one of these. */
    public boolean matches(String carMake, String carModel) {
        String m = key(make);
        if (m.isEmpty() || !m.equals(key(carMake))) {
            return false;
        }
        return model == null || key(model).equals(key(carModel));
    }

    /** Lower case without accents and anything but letters and digits ("Santa-Fe" = "santa fe"). */
    static String key(String s) {
        if (s == null) {
            return "";
        }
        String n = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        return n.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
