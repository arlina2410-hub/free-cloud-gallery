package com.fcg.core.media

import com.fcg.core.model.MediaCategory
import com.fcg.core.model.MediaPermissionState
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.LocalDateTime
import java.time.ZoneOffset

class MediaUnitTest {
    @Test
    fun legacyExternalStoragePermissionMapsToFullOrDenied() {
        val granted = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 29, readExternalStorageGranted = true),
        )
        assertThat(granted.state).isEqualTo(MediaPermissionState.FULL)
        assertThat(granted.availableCategories)
            .containsExactly(MediaCategory.PHOTO, MediaCategory.VIDEO, MediaCategory.FILE)

        val denied = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 32, readExternalStorageGranted = false),
        )
        assertThat(denied.state).isEqualTo(MediaPermissionState.DENIED)
        assertThat(denied.availableCategories).isEmpty()
    }

    @Test
    fun android13GranularMediaPermissionsAreReportedTruthfully() {
        val none = MediaPermissionMapper.map(PermissionSignals(sdkInt = 33))
        assertThat(none.state).isEqualTo(MediaPermissionState.DENIED)

        val photosOnly = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 33, readImagesGranted = true),
        )
        assertThat(photosOnly.state).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(photosOnly.availableCategories).containsExactly(MediaCategory.PHOTO)

        val both = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 33, readImagesGranted = true, readVideoGranted = true),
        )
        assertThat(both.state).isEqualTo(MediaPermissionState.FULL)
        assertThat(both.availableCategories)
            .containsExactly(MediaCategory.PHOTO, MediaCategory.VIDEO)
    }

    @Test
    fun android14SelectedPhotosIsPartialAndNeverPromotedToFull() {
        val selectedOnly = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 34, selectedVisualUserGranted = true),
        )
        assertThat(selectedOnly.state).isEqualTo(MediaPermissionState.PARTIAL)
        assertThat(selectedOnly.availableCategories)
            .containsExactly(MediaCategory.PHOTO, MediaCategory.VIDEO)

        val imagesPlusSelected = MediaPermissionMapper.map(
            PermissionSignals(
                sdkInt = 34,
                readImagesGranted = true,
                selectedVisualUserGranted = true,
            ),
        )
        assertThat(imagesPlusSelected.state).isEqualTo(MediaPermissionState.PARTIAL)

        val full = MediaPermissionMapper.map(
            PermissionSignals(sdkInt = 35, readImagesGranted = true, readVideoGranted = true),
        )
        assertThat(full.state).isEqualTo(MediaPermissionState.FULL)
        assertThat(full.availableCategories)
            .containsExactly(MediaCategory.PHOTO, MediaCategory.VIDEO)

        val denied = MediaPermissionMapper.map(PermissionSignals(sdkInt = 35))
        assertThat(denied.state).isEqualTo(MediaPermissionState.DENIED)
        assertThat(denied.availableCategories).isEmpty()
    }

    @Test
    fun exifDateParserAcceptsOnlyStrictExifTimestampsInUtc() {
        val expected = LocalDateTime.of(2024, 5, 6, 7, 8, 9)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()
        assertThat(ExifDateParser.parse("2024:05:06 07:08:09")).isEqualTo(expected)
        assertThat(ExifDateParser.parse("  2024:05:06 07:08:09 ")).isEqualTo(expected)
        assertThat(ExifDateParser.parse(null)).isNull()
        assertThat(ExifDateParser.parse("")).isNull()
        assertThat(ExifDateParser.parse("2024-05-06 07:08:09")).isNull()
        assertThat(ExifDateParser.parse("2024:13:06 07:08:09")).isNull()
        assertThat(ExifDateParser.parse("2024:05:06 07:08:09 extra")).isNull()
        assertThat(ExifDateParser.parse("0000:00:00 00:00:00")).isNull()
    }

    @Test
    fun exifReaderReturnsNullForMalformedInputWithoutThrowing() {
        val garbage = ByteArrayInputStream(byteArrayOf(1, 2, 3, 4, 5))
        assertThat(ExifMetadataReader.readCaptureDateMillis(garbage)).isNull()
        val empty = ByteArrayInputStream(ByteArray(0))
        assertThat(ExifMetadataReader.readCaptureDateMillis(empty)).isNull()
    }
}
