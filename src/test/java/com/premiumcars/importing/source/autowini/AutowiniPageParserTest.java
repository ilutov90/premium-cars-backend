package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.premiumcars.catalog.domain.CarFeature;
import com.premiumcars.catalog.domain.CarSpecs;
import com.premiumcars.catalog.domain.FuelType;
import com.premiumcars.catalog.domain.SpecGroup;
import com.premiumcars.catalog.domain.Transmission;
import com.premiumcars.importing.source.autowini.AutowiniClient.Page;
import com.premiumcars.importing.source.autowini.AutowiniPageParser.ParsedPage;

class AutowiniPageParserTest {

    private static String page(String name) throws IOException {
        try (InputStream in = AutowiniPageParserTest.class.getResourceAsStream("/pages/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void readsListing() throws IOException {
        ParsedPage page = AutowiniPageParser.parse(page("autowini-IC4960158.html"), "IC4960158");
        CarSpecs specs = AutowiniPageParser.toSpecs(page);

        assertThat(page.itemId()).isEqualTo("IC4960158");
        assertThat(page.fields()).containsEntry("location", "S.Korea");
        assertThat(page.price()).isEqualByComparingTo("9250");
        assertThat(page.currency()).isEqualTo("USD");

        assertThat(specs.title()).isEqualTo("Audi Q7 (4M) 45 TDI Quattro Sport");
        assertThat(specs.make()).isEqualTo("Audi");
        assertThat(specs.model()).isEqualTo("Q7");
        assertThat(specs.trim()).isEqualTo("(4M) 45 TDI Quattro Sport");
        assertThat(specs.year()).isEqualTo(2016);
        assertThat(specs.mileageKm()).isEqualTo(258_850);
        assertThat(specs.engineCc()).isEqualTo(2967);
        assertThat(specs.fuelType()).isEqualTo(FuelType.DIESEL);
        assertThat(specs.transmission()).isEqualTo(Transmission.AUTOMATIC);
        assertThat(specs.bodyType()).isEqualTo("SUV");
        assertThat(specs.color()).isEqualTo("Charcoal");
    }

    @Test
    void collectsLargePhotosOnce() throws IOException {
        ParsedPage page = AutowiniPageParser.parse(page("autowini-IC4960158.html"), "IC4960158");

        assertThat(page.images()).containsExactly(
                "https://imagebox.autowini.com/upload/U2021091190104/car/CI202604040004766237/7050ec7f-97d7-4524-8c47-9366bf201ef5_1024.jpg",
                "https://imagebox.autowini.com/upload/U2021091190104/car/CI202604040004766237/5361c6c9-3d70-4fd6-ab28-62a77e0c647f_1024.jpg",
                "https://imagebox.autowini.com/upload/U2021091190104/car/CI202604040004766237/0f3c2a9e-new-style-photo.jpeg");
        assertThat(AutowiniPageParser.imageCandidates(page.images().get(1))).hasSize(3)
                .last().asString().endsWith("5361c6c9-3d70-4fd6-ab28-62a77e0c647f.jpg");
    }

    /** A real page (fragments, see the file): the site menu repeats the labels before the listing's own. */
    @Test
    void readsTheRealDesktopPageWithItsHiddenPrice() throws IOException {
        ParsedPage page = AutowiniPageParser.parse(page("autowini-IC5354760.html"), "IC5354760");
        CarSpecs specs = AutowiniPageParser.toSpecs(page);

        assertThat(page.itemId()).isEqualTo("IC5354760");
        // the listing's values, not the menu's lists
        assertThat(page.fields()).containsEntry("make", "Hyundai")
                .containsEntry("fuel", "Gasoline")
                .containsEntry("vehicle_type", "SUV")
                .containsEntry("location", "S.Korea")
                // without the tooltip, whose "mileage" would turn the kilometres into miles
                .containsEntry("km", "116,710Km (Actual)");
        assertThat(specs.title()).isEqualTo("Hyundai SantaFe (MX5) Gasoline 2.5T 2WD Prestige");
        assertThat(specs.model()).isEqualTo("SantaFe");
        assertThat(specs.year()).isEqualTo(2024);
        assertThat(specs.mileageKm()).isEqualTo(116_710);
        assertThat(specs.engineCc()).isEqualTo(2497);
        assertThat(specs.fuelType()).isEqualTo(FuelType.PETROL);
        assertThat(specs.transmission()).isEqualTo(Transmission.AUTOMATIC);
        assertThat(specs.color()).isEqualTo("Black");

        // the seller's options, as mobile.bg extras (LHD: no "Десен волан")
        assertThat(page.options()).containsExactly("Park Assist Sensor", "Full Auto Air Conditioner", "Heating Seat",
                "Power Seat", "Cooling Seat", "Cruise Control");
        assertThat(specs.features()).containsExactly(CarFeature.PARKING_SENSORS, CarFeature.VENTILATED_SEATS,
                CarFeature.POWER_SEATS, CarFeature.CLIMATE_CONTROL, CarFeature.HEATED_SEATS,
                CarFeature.CRUISE_CONTROL);
        assertThat(specs.sheet()).extracting(SpecGroup::name).containsExactly("Safety Device", "Interior Option");

        // the BIS price autowini shows buyers: seller's 18,244 + BIS fee 912 + expenses 75 (USD, FOB Incheon)
        assertThat(page.price()).isEqualByComparingTo("19231");
        assertThat(page.currency()).isEqualTo("USD");
        assertThat(page.discount()).isNull();
    }

    /** The mobile page, what the server gets (autowini refuses it the desktop page): options are a list there. */
    @Test
    void readsTheOptionsOfTheMobilePage() throws IOException {
        ParsedPage page = AutowiniPageParser.parse(page("autowini-mobile-IC5341711.html"), "IC5341711");
        CarSpecs specs = AutowiniPageParser.toSpecs(page);

        assertThat(page.options()).containsExactly("Park Assist Sensor", "Full Auto Air Conditioner", "Heating Seat",
                "Memory Seat", "Power Seat", "Cooling Seat", "Cruise Control");
        assertThat(specs.features()).contains(CarFeature.PARKING_SENSORS, CarFeature.HEATED_SEATS,
                CarFeature.VENTILATED_SEATS, CarFeature.CRUISE_CONTROL);
        // the whole options block is kept for the car page, by group
        assertThat(specs.sheet()).extracting(SpecGroup::name).containsExactly("Safety Device", "Interior Option");
        assertThat(specs.sheet().get(1).items()).extracting(SpecGroup.Item::name).contains("Memory Seat");
        assertThat(specs.sheet().get(1).items()).allSatisfy(i -> assertThat(i.value()).isEmpty());
        assertThat(specs.year()).isEqualTo(2021);
    }

    @Test
    void hiddenPriceAndDiscounts() {
        String html = """
                <ul class="infoTbl"><li><dl><dt>Item No.</dt><dd>IC1</dd></dl></li></ul>
                <input type="hidden" id="i_iPrice" value="10000">
                <input type="hidden" id="i_iBisPrice" value="10,575">
                <input type="hidden" id="i_iBisDiscount" value="0">
                <input type="hidden" id="i_iBisDiscountByEvent" value="200">
                <input type="hidden" id="i_iBisDiscountByMembership" value="50">
                """;
        ParsedPage page = AutowiniPageParser.parse(html, "IC1");
        assertThat(page.price()).isEqualByComparingTo("10575");
        assertThat(page.discount()).isEqualByComparingTo("250");

        // a member who may not see prices: empty or zero, then nothing (the admin enters the price)
        ParsedPage hidden = AutowiniPageParser.parse("""
                <dl><dt>Item No.</dt><dd>IC2</dd></dl>
                <input type="hidden" id="i_iBisPrice" value="">
                <input type="hidden" id="i_iBisDiscountByEvent" value="200">
                """, "IC2");
        assertThat(hidden.price()).isNull();
        assertThat(hidden.discount()).isNull();
        ParsedPage zero = AutowiniPageParser.parse("<input type=\"hidden\" id=\"i_iBisPrice\" value=\"0\">", "IC3");
        assertThat(zero.price()).isNull();
    }

    @Test
    void sellersNewPrefixesLeaveTheModel() {
        assertThat(AutowiniPageParser.withoutNew("All New 5 Series")).isEqualTo("5 Series");
        assertThat(AutowiniPageParser.withoutNew("The New Grandeur")).isEqualTo("Grandeur");
        assertThat(AutowiniPageParser.withoutNew("All NEW K3")).isEqualTo("K3");
        assertThat(AutowiniPageParser.withoutNew("The All New Tucson")).isEqualTo("Tucson");
        assertThat(AutowiniPageParser.withoutNew("Q7")).isEqualTo("Q7");
        assertThat(AutowiniPageParser.withoutNew("New")).isEqualTo("New");
        assertThat(AutowiniPageParser.withoutNew("Newport")).isEqualTo("Newport");
    }

    @Test
    void urls() {
        assertThat(AutowiniPageParser.itemId("https://www.autowini.com/Cars/ic4960158/cars-detail")).isEqualTo("IC4960158");
        assertThat(AutowiniPageParser.mobileUrl("IC4960158")).isEqualTo("https://m.autowini.com/items/IC4960158");
    }

    @Test
    void recognisesKeycloakPages() {
        assertThat(AutowiniClient.looksLikeKeycloak(new Page(200,
                "https://member-auth.tradewini.com/realms/tradewini/protocol/openid-connect/auth?client_id=x",
                "<form id=\"kc-form-login\" action=\"https://member-auth.tradewini.com/login-actions/authenticate\">")))
                .isTrue();
        assertThat(AutowiniClient.looksLikeKeycloak(new Page(200, "https://www.autowini.com/", "<html>home</html>")))
                .isFalse();
    }

    @Test
    void testToSpecs_DesktopPageWithMakeModelClassRow_ReadsMakeModelAndTrim() throws IOException {
        ParsedPage page = AutowiniPageParser.parse(page("autowini-IC4715272.html"), "IC4715272");
        CarSpecs specs = AutowiniPageParser.toSpecs(page);

        assertThat(page.itemId()).isEqualTo("IC4715272");
        assertThat(page.price()).isEqualByComparingTo("7984");
        assertThat(specs.title()).isEqualTo("Hyundai Grandeur IG 2.4 Modern");
        assertThat(specs.make()).isEqualTo("Hyundai");
        assertThat(specs.model()).isEqualTo("Grandeur IG");
        assertThat(specs.trim()).isEqualTo("2.4 Modern");
        assertThat(specs.year()).isEqualTo(2018);
        assertThat(specs.fuelType()).isEqualTo(FuelType.PETROL);
    }

    @Test
    void testToSpecs_MobilePageWithExportNameInBrackets_LeavesTheExportNameOut() throws IOException {
        CarSpecs specs = AutowiniPageParser.toSpecs(
                AutowiniPageParser.parse(page("autowini-mobile-IC4715272.html"), "IC4715272"));

        assertThat(specs.title()).isEqualTo("Hyundai Grandeur IG 2.4 Modern");
        assertThat(specs.make()).isEqualTo("Hyundai");
        assertThat(specs.model()).isEqualTo("Grandeur IG");
        assertThat(specs.trim()).isEqualTo("2.4 Modern");
    }

    @Test
    void testToSpecs_MobilePageWithMakeOfTwoWords_KeepsTheWholeMake() throws IOException {
        CarSpecs specs = AutowiniPageParser.toSpecs(
                AutowiniPageParser.parse(page("autowini-mobile-IC5011360.html"), "IC5011360"));

        assertThat(specs.title()).isEqualTo("Mercedes Benz E Class W213 E300");
        assertThat(specs.make()).isEqualTo("Mercedes Benz");
        assertThat(specs.model()).isEqualTo("E Class W213");
        assertThat(specs.trim()).isEqualTo("E300");
        assertThat(specs.year()).isEqualTo(2017);
    }

    @Test
    void testToSpecs_PageWithoutAnyMakeRow_HasNoMake() {
        CarSpecs specs = AutowiniPageParser.toSpecs(AutowiniPageParser.parse(
                "<dl><dt>Model Year</dt><dd>2018</dd><dt>Make / Model / Trim</dt><dd>Kia / K5 / LX</dd></dl>",
                "IC1"));

        assertThat(specs.make()).isNull();
        assertThat(specs.title()).isEqualTo("Car");
    }

    @Test
    void testParse_OdometerTooltipLeftInTheValue_KmNotReadAsMiles() {
        String html = "<html><body><dl><dt>Odometer Reading</dt><dd>126,062Km (Actual)<a class=\"tip\">!"
                + "<div class=\"dv2-tip\">\"Actual km\" means the seller confirms the mileage is genuine.</div></a>"
                + "</dd></dl></body></html>";

        AutowiniPageParser.ParsedPage page = AutowiniPageParser.parse(html, "IC5749053");

        assertThat(AutowiniPageParser.toSpecs(page).mileageKm()).isEqualTo(126_062);
    }

    @Test
    void testKm_TextVariants_KmAsShown() {
        assertThat(AutowiniPageParser.km("116,710Km (Actual)")).isEqualTo(116_710);
        assertThat(AutowiniPageParser.km("261,192 Km (Actual) the mileage is genuine")).isEqualTo(261_192);
        assertThat(AutowiniPageParser.km("45000")).isEqualTo(45_000);
        assertThat(AutowiniPageParser.km("Ask the seller")).isNull();
        assertThat(AutowiniPageParser.km(null)).isNull();
    }

    @Test
    void testTotalImageCount_NextFlightData_Count() {
        String html = "<script>self.__next_f.push([1,\"{\\\"images\\\":[],\\\"totalImageCount\\\":27}\"])</script>";

        assertThat(AutowiniPageParser.totalImageCount(html)).isEqualTo(27);
        assertThat(AutowiniPageParser.totalImageCount("{\"totalImageCount\":12}")).isEqualTo(12);
        assertThat(AutowiniPageParser.totalImageCount("<html></html>")).isZero();
    }
}
