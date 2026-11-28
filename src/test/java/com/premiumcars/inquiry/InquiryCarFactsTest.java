package com.premiumcars.inquiry;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.FuelType;
import com.premiumcars.inquiry.InquiryCarFacts.Kind;

class InquiryCarFactsTest {

    private static final List<String> MAKES = List.of("Kia", "Land Rover", "Land", "Mercedes-Benz");

    @Test
    void testFromMessage_makeModelAndYear_allRead() {
        assertThat(InquiryCarFacts.fromMessage("Търся: Kia Sportage, от 2021 г.", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, "Kia", "Sportage", 2021, null, null, null, null));
    }

    @Test
    void testFromMessage_twoWordMake_longestKnownMakeTaken() {
        assertThat(InquiryCarFacts.fromMessage("Търся: land rover Range Rover Sport", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, "Land Rover", "Range Rover Sport", null, null, null,
                        null, null));
    }

    @Test
    void testFromMessage_unknownMake_firstWordIsTheMake() {
        assertThat(InquiryCarFacts.fromMessage("Търся: Zeekr 7X, от 2024 г.", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, "Zeekr", "7X", 2024, null, null, null, null));
    }

    @Test
    void testFromMessage_yearOnly_noMake() {
        assertThat(InquiryCarFacts.fromMessage("Търся: от 2019 г.", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, null, null, 2019, null, null, null, null));
    }

    @Test
    void testFromMessage_makeOnly_noModel() {
        assertThat(InquiryCarFacts.fromMessage("Търся: Mercedes-Benz", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, "Mercedes-Benz", null, null, null, null, null, null));
    }

    @Test
    void testFromMessage_nothingChosen_emptySearch() {
        assertThat(InquiryCarFacts.fromMessage("Търся кола (без избрани марка, модел и година).", MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, null, null, null, null, null, null, null));
    }

    @Test
    void testFromMessage_otherText_unknown() {
        assertThat(InquiryCarFacts.fromMessage("Is the car still available?", MAKES).kind())
                .isEqualTo(Kind.UNKNOWN);
        assertThat(InquiryCarFacts.fromMessage(null, MAKES).kind()).isEqualTo(Kind.UNKNOWN);
    }

    @Test
    void testOfSearch_makeInOtherCase_catalogSpelling() {
        assertThat(InquiryCarFacts.ofSearch(" KIA ", " ", 2020, MAKES))
                .isEqualTo(new InquiryCarFacts(Kind.SEARCH, "Kia", null, 2020, null, null, null, null));
    }

    @Test
    void testOfCar_hybrid_fuelAndEngineKept() {
        CarSpecs specs = CarSpecs.builder().title("Kia Sorento").make("Kia").model("Sorento").year(2022)
                .fuelType(FuelType.HYBRID).engineCc(1598).engine("1.6 T-GDi").powerHp(230).build();

        assertThat(InquiryCarFacts.ofCar(specs))
                .isEqualTo(new InquiryCarFacts(Kind.CAR, "Kia", "Sorento", 2022, FuelType.HYBRID, 1598, "1.6 T-GDi",
                        230));
    }
}
