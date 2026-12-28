package com.premiumcars.importing.browser;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PlaywrightBrowserFetchMessagesTest {

    @Test
    void testFirstLine_StackTrace_OnlyFirstLine() {
        String message = "Execution context was destroyed, most likely because of a navigation\n    at Object.evaluate\n  at x";
        assertThat(PlaywrightBrowserFetch.firstLine(message))
                .isEqualTo("Execution context was destroyed, most likely because of a navigation");
    }

    @Test
    void testFirstLine_DriverError_ItsMessage() {
        assertThat(PlaywrightBrowserFetch.firstLine(
                "Error {\n  message='TypeError: Failed to fetch\n    at eval (eval at evaluate)\n  name='Error\n}"))
                .isEqualTo("TypeError: Failed to fetch");
        assertThat(PlaywrightBrowserFetch.firstLine("Error {\n  message='Target crashed'\n  name='Error'\n}"))
                .isEqualTo("Target crashed");
    }

    @Test
    void testFirstLine_NullOrBlank_Empty() {
        assertThat(PlaywrightBrowserFetch.firstLine(null)).isEmpty();
        assertThat(PlaywrightBrowserFetch.firstLine("\n \n")).isEmpty();
    }

    @Test
    void testIsNavigation_DestroyedContext_True() {
        assertThat(PlaywrightBrowserFetch
                .isNavigation("Execution context was destroyed, most likely because of a navigation")).isTrue();
    }

    @Test
    void testIsNavigation_OtherError_False() {
        assertThat(PlaywrightBrowserFetch.isNavigation("Target page, context or browser has been closed")).isFalse();
        assertThat(PlaywrightBrowserFetch.isNavigation(null)).isFalse();
    }
}
