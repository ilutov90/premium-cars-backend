package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.catalog.domain.CarImage;

class AutowiniPhotoRepairTest {

    private static final String BASE = "https://imagebox.autowini.com/upload/U1/car/CI1/";

    @Test
    void testMissing_FiveOfMany_RestInListingOrderUpToRoom() {
        List<CarImage> have = new ArrayList<>();
        List<String> listing = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            listing.add(BASE + "p" + i + "_1024.jpg");
        }
        for (int i = 0; i < 5; i++) {
            have.add(new CarImage(i, 1, "r2:cars/1/" + i + ".jpg", BASE + "p" + i + "_1024.jpg", i));
        }

        List<String> missing = AutowiniPhotoRepair.missing(have, listing, 15);

        assertThat(missing).hasSize(15).first().isEqualTo(BASE + "p5_1024.jpg");
        assertThat(missing).last().isEqualTo(BASE + "p19_1024.jpg");
    }

    @Test
    void testMissing_SamePhotoOtherSize_Skipped() {
        List<CarImage> have = List.of(new CarImage(1, 1, "x.jpg", BASE + "a_320.jpg", 0));

        assertThat(AutowiniPhotoRepair.missing(have, List.of(BASE + "a_1024.jpg", BASE + "b_1024.jpg"), 10))
                .containsExactly(BASE + "b_1024.jpg");
    }

    @Test
    void testMissing_NoRoom_Empty() {
        assertThat(AutowiniPhotoRepair.missing(List.of(), List.of(BASE + "a_1024.jpg"), 0)).isEmpty();
    }
}
