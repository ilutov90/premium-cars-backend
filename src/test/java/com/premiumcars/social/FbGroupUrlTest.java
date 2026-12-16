package com.premiumcars.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.premiumcars.common.BadRequestException;

class FbGroupUrlTest {

    @Test
    void testNormalise_MobileHostWithQueryAndSlash_CanonicalLink() {
        assertThat(FbGroupUrl.normalise("  https://m.facebook.com/groups/123456/?ref=share#x "))
                .isEqualTo("https://www.facebook.com/groups/123456");
    }

    @Test
    void testNormalise_BareHostAndWebHost_WwwHost() {
        assertThat(FbGroupUrl.normalise("https://facebook.com/groups/cars.bg"))
                .isEqualTo("https://www.facebook.com/groups/cars.bg");
        assertThat(FbGroupUrl.normalise("https://web.facebook.com/groups/cars.bg/"))
                .isEqualTo("https://www.facebook.com/groups/cars.bg");
    }

    @Test
    void testNormalise_UpperCaseHost_Accepted() {
        assertThat(FbGroupUrl.normalise("HTTPS://WWW.Facebook.com/groups/abc"))
                .isEqualTo("https://www.facebook.com/groups/abc");
    }

    @Test
    void testNormalise_Http_Rejected() {
        assertThatThrownBy(() -> FbGroupUrl.normalise("http://www.facebook.com/groups/1"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testNormalise_OtherHostOrPath_Rejected() {
        assertThatThrownBy(() -> FbGroupUrl.normalise("https://evilfacebook.com/groups/1"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FbGroupUrl.normalise("https://www.facebook.com/premiumcarsimport"))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FbGroupUrl.normalise("https://www.facebook.com/groups/"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testNormalise_BlankOrNull_Rejected() {
        assertThatThrownBy(() -> FbGroupUrl.normalise(" ")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> FbGroupUrl.normalise(null)).isInstanceOf(BadRequestException.class);
    }

    @Test
    void testNormalise_TooLong_Rejected() {
        String url = "https://www.facebook.com/groups/" + "a".repeat(FbGroupUrl.MAX_LENGTH);
        assertThatThrownBy(() -> FbGroupUrl.normalise(url)).isInstanceOf(BadRequestException.class);
    }
}
