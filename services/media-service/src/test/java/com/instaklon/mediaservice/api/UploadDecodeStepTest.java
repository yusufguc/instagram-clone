package com.instaklon.mediaservice.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UploadDecodeStepTest {

	@Test
	void landscapeAndPortraitPhotosAreDecodedToAboutTwelveHundredPixelsOnTheLongerSide() {
		assertThat(UploadService.decodeStep(8000, 6000)).isEqualTo(7);
		assertThat(UploadService.decodeStep(6000, 8000)).isEqualTo(7);
	}

	@Test
	void aSmallImageIsNotSubsampled() {
		assertThat(UploadService.decodeStep(300, 200)).isEqualTo(1);
	}

	@Test
	void aTinyButVeryTallImageStaysWithinTheDecodeBudgetAndKeepsAThumbnailWidthOfPixels() {
		int step = UploadService.decodeStep(1200, 40_000);

		assertThat(1200 / step).isGreaterThanOrEqualTo(300);
		assertThat((long) (1200 / step + 1) * (40_000 / step + 1)).isLessThanOrEqualTo(4_000_000L);
	}

	@Test
	void theTwelveHundredByFiftyThousandStripThatExhaustedTheHeapIsRefusedByItsHeader() {
		assertThatThrownBy(() -> UploadService.decodeStep(1200, 50_000)).isInstanceOf(InvalidUploadException.class);
	}

	@Test
	void anExtremelyNarrowStripIsSubsampledByThePixelBudget() {
		int step = UploadService.decodeStep(100, 500_000);

		assertThat((long) (100 / step + 1) * (500_000 / step + 1)).isLessThanOrEqualTo(4_000_000L);
	}

	@Test
	void fiftyMegapixelsPassAndOneMorePixelRowIsRefused() {
		assertThat(UploadService.decodeStep(10_000, 5_000)).isPositive();
		assertThatThrownBy(() -> UploadService.decodeStep(10_001, 5_000)).isInstanceOf(InvalidUploadException.class);
	}

	@Test
	void theProductOfTheSidesCannotOverflow() {
		assertThatThrownBy(() -> UploadService.decodeStep(Integer.MAX_VALUE, Integer.MAX_VALUE)).isInstanceOf(InvalidUploadException.class);
	}

}
