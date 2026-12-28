package com.premiumcars.importing.source.autowini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.premiumcars.autoimport.AutoImportInstance;
import com.premiumcars.autoimport.AutoImportRunner;
import com.premiumcars.catalog.domain.CarImage;
import com.premiumcars.catalog.domain.CarSource;
import com.premiumcars.catalog.repo.CarImageRepository;
import com.premiumcars.catalog.repo.CarPhotoGapRepository;
import com.premiumcars.catalog.repo.CarPhotoGapRepository.Due;
import com.premiumcars.importing.ImportService;
import com.premiumcars.importing.SourceBlockedException;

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

    private static final Due CAR = new Due(7, "https://www.autowini.com/Cars/IC4757292/cars-detail", 0);

    private final CarPhotoGapRepository gaps = mock(CarPhotoGapRepository.class);
    private final CarImageRepository images = mock(CarImageRepository.class);
    private final AutowiniClient client = mock(AutowiniClient.class);
    private final ImportService importService = mock(ImportService.class);
    private final AutoImportRunner runner = mock(AutoImportRunner.class);
    private final AutowiniPhotoRepair repair = new AutowiniPhotoRepair(gaps, images, client, importService,
            mock(AutoImportInstance.class), runner, true);

    private static AutowiniClient.ItemImages listing(int shown, int total) {
        return new AutowiniClient.ItemImages(java.util.stream.IntStream.range(0, shown)
                .mapToObj(i -> BASE + "p" + i + "_1024.jpg").toList(), total);
    }

    private static List<CarImage> have(int n) {
        return java.util.stream.IntStream.range(0, n)
                .mapToObj(i -> new CarImage(i, 7, "x" + i, BASE + "p" + i + "_1024.jpg", i)).toList();
    }

    @Test
    void testRepair_AllPhotosShown_CarCompletedUpToTheLimit() {
        when(client.itemImages("IC4757292")).thenReturn(listing(60, 60));
        when(images.findByCarId(7)).thenReturn(have(5));
        when(importService.appendPhotos(eq(7L), any(), anyList())).thenReturn(25);

        assertThat(repair.repair(CAR)).isEqualTo(new AutowiniPhotoRepair.Result(25, true, false));
        verify(gaps).completed(7, 60);
    }

    @Test
    void testRepair_StillFivePhotosShown_AskedAgainLater() {
        when(client.itemImages("IC4757292")).thenReturn(listing(5, 60));
        when(images.findByCarId(7)).thenReturn(have(5));

        assertThat(repair.repair(CAR).complete()).isFalse();
        verify(gaps).failed(eq(7L), eq(60), eq("autowini showed 5 of 60 photos"), any());
        verify(importService, never()).appendPhotos(anyLong(), any(), anyList());
    }

    @Test
    void testRepair_SomeDownloadsFail_AskedAgainLater() {
        when(client.itemImages("IC4757292")).thenReturn(listing(12, 12));
        when(images.findByCarId(7)).thenReturn(have(5));
        when(importService.appendPhotos(eq(7L), any(), anyList())).thenReturn(4);

        assertThat(repair.repair(CAR).complete()).isFalse();
        verify(gaps).failed(eq(7L), eq(12), eq("Downloaded 4 of 7 missing photos"), any());
    }

    @Test
    void testRepair_ListingHasFivePhotos_OffTheList() {
        when(client.itemImages("IC4757292")).thenReturn(listing(5, 5));
        when(images.findByCarId(7)).thenReturn(have(5));

        assertThat(repair.repair(CAR).complete()).isTrue();
        verify(gaps).remove(7);
    }

    @Test
    void testRun_SignInDoesNotWork_NothingAskedAndNoAttemptCounted() {
        when(gaps.due(eq(CarSource.AUTOWINI), anyInt())).thenReturn(List.of(CAR));

        repair.run();

        verify(client, never()).itemImages(any());
        verify(gaps, never()).failed(anyLong(), any(), any(), any());
    }

    @Test
    void testRun_AutowiniRefusesTheServer_StopsWithoutCountingAttempts() {
        Due next = new Due(8, CAR.sourceUrl(), 0);
        when(gaps.due(eq(CarSource.AUTOWINI), anyInt())).thenReturn(List.of(CAR, next));
        when(client.signIn()).thenReturn(true);
        when(client.itemImages(any())).thenThrow(new SourceBlockedException(429, "refused"));

        repair.run();

        verify(client).itemImages(any());
        verify(gaps, never()).failed(anyLong(), any(), any(), any());
    }

    @Test
    void testRun_NoPhotoDownloadsForCarsInARow_StopsTheBatch() {
        when(gaps.due(eq(CarSource.AUTOWINI), anyInt())).thenReturn(java.util.Collections.nCopies(10, CAR));
        when(client.signIn()).thenReturn(true);
        when(client.itemImages(any())).thenReturn(listing(12, 12));
        when(images.findByCarId(7)).thenReturn(have(5));

        realPause().run();

        verify(client, org.mockito.Mockito.times(3)).itemImages(any());
    }

    private AutowiniPhotoRepair realPause() {
        AutoImportInstance instance = new AutoImportInstance(true, java.time.Duration.ZERO, java.time.Duration.ZERO,
                java.time.Duration.ZERO, List.of(), java.time.Duration.ZERO, java.util.Set.of());
        return new AutowiniPhotoRepair(gaps, images, client, importService, instance, runner, true);
    }

    @Test
    void testAllImages_TotalNotStatedAndApiSilent_TotalUnknown() {
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client,
                mock(com.premiumcars.importing.browser.PageRenderer.class));
        List<String> page = listing(5, 5).urls();

        assertThat(adapter.allImages("IC1", page, 0, new ArrayList<>()))
                .isEqualTo(new AutowiniSourceAdapter.Photos(page, 0));
    }

    @Test
    void testAllImages_TotalNotStatedApiHasMore_AllPhotos() {
        AutowiniSourceAdapter adapter = new AutowiniSourceAdapter(client,
                mock(com.premiumcars.importing.browser.PageRenderer.class));
        when(client.itemImages("IC1")).thenReturn(listing(12, 12));

        assertThat(adapter.allImages("IC1", listing(5, 5).urls(), 0, new ArrayList<>()))
                .isEqualTo(new AutowiniSourceAdapter.Photos(listing(12, 12).urls(), 12));
    }
}
