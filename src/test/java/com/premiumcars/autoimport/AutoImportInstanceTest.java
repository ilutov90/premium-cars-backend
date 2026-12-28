package com.premiumcars.autoimport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.format.support.DefaultFormattingConversionService;

import com.premiumcars.catalog.domain.CarSource;

class AutoImportInstanceTest {

    private static AutoImportInstance instance(boolean enabled, String... sources) {
        return new AutoImportInstance(enabled, Duration.ZERO, Duration.ZERO, Duration.ZERO, List.of(), Duration.ZERO,
                List.of(sources));
    }

    @Test
    void testRunsHere_noSourcesListed_everySite() {
        AutoImportInstance all = instance(true);

        assertThat(CarSource.values()).allMatch(all::runsHere);
    }

    @Test
    void testRunsHere_sourcesListed_onlyThoseSites() {
        AutoImportInstance server = instance(true, " autowini ", "AUTOTRADER_CA", "");

        assertThat(server.runsHere(CarSource.AUTOWINI)).isTrue();
        assertThat(server.runsHere(CarSource.AUTOTRADER_CA)).isTrue();
        assertThat(server.runsHere(CarSource.GUAZI)).isFalse();
        assertThat(server.sources()).isEqualTo(Set.of(CarSource.AUTOWINI, CarSource.AUTOTRADER_CA));
    }

    @Test
    void testRunsHere_importSwitchedOff_noSite() {
        AutoImportInstance off = instance(false, "GUAZI");

        assertThat(CarSource.values()).noneMatch(off::runsHere);
    }

    @Test
    void testConstructor_sourcesProperty_wiredBySpring() {
        new ApplicationContextRunner()
                .withInitializer(c -> c.getBeanFactory().setConversionService(new DefaultFormattingConversionService()))
                .withBean(AutoImportInstance.class)
                .withPropertyValues("app.auto-import.sources=GUAZI")
                .run(ctx -> assertThat(ctx.getBean(AutoImportInstance.class).sources())
                        .containsExactly(CarSource.GUAZI));
    }

    @Test
    void testParse_unknownSite_refused() {
        assertThatThrownBy(() -> instance(true, "GUAZZI")).isInstanceOf(IllegalArgumentException.class);
    }
}
