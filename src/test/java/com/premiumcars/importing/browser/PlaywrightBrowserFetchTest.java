package com.premiumcars.importing.browser;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.microsoft.playwright.BrowserType;

class PlaywrightBrowserFetchTest {

    @Test
    void testVisitorOptions_Always_HidesAutomationControlled() {
        BrowserType.LaunchOptions o = PlaywrightBrowserFetch.visitorOptions(true, null);
        assertThat(o.args).contains("--disable-blink-features=AutomationControlled");
    }

    @Test
    void testVisitorOptions_Always_IgnoresEnableAutomation() {
        BrowserType.LaunchOptions o = PlaywrightBrowserFetch.visitorOptions(true, null);
        assertThat(o.ignoreDefaultArgs).contains("--enable-automation");
    }

    @Test
    void testVisitorOptions_ConfiguredChannel_IsUsed() {
        assertThat(PlaywrightBrowserFetch.visitorOptions(false, "chrome").channel).isEqualTo("chrome");
    }

    @Test
    void testVisitorOptions_FullChromiumChannel_IsUsed() {
        BrowserType.LaunchOptions o = PlaywrightBrowserFetch.visitorOptions(true, PlaywrightPageRenderer.FULL_CHROMIUM);
        assertThat(o.channel).isEqualTo("chromium");
    }

    @Test
    void testVisitorOptions_NoChannel_LeavesChannelUnset() {
        assertThat(PlaywrightBrowserFetch.visitorOptions(true, null).channel).isNull();
    }

    @Test
    void testVisitorOptions_HeadlessFlag_IsKept() {
        assertThat(PlaywrightBrowserFetch.visitorOptions(true, null).headless).isTrue();
        assertThat(PlaywrightBrowserFetch.visitorOptions(false, null).headless).isFalse();
    }
}
