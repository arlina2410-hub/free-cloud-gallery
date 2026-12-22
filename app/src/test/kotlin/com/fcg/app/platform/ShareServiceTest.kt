package com.fcg.app.platform

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import com.fcg.app.testItem
import com.fcg.core.model.LocalAccessState
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareServiceTest {
    private fun service(starter: (Intent) -> Unit = {}): AndroidShareService =
        AndroidShareService(androidx.test.core.app.ApplicationProvider.getApplicationContext(), starter)

    @Test
    fun singleItemShareUsesContentUriClipDataAndReadGrant() {
        val service = service()
        val item = testItem("lm_1", "photo.jpg", mime = "image/jpeg")
        val built = service.buildShareIntent(listOf(item))
        assertThat(built).isInstanceOf(AndroidShareService.BuildResult.Ready::class.java)
        built as AndroidShareService.BuildResult.Ready
        assertThat(built.uriCount).isEqualTo(1)
        assertThat(built.mimeType).isEqualTo("image/jpeg")
        val chooser = built.chooser
        assertThat(chooser.action).isEqualTo(Intent.ACTION_CHOOSER)
        assertThat(chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)

        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertThat(send.action).isEqualTo(Intent.ACTION_SEND)
        assertThat(send.type).isEqualTo("image/jpeg")
        val stream = send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertThat(stream.scheme).isEqualTo("content")
        assertThat(stream.toString()).isEqualTo(item.contentUri)
        assertThat(send.clipData).isNotNull()
        assertThat(send.clipData!!.itemCount).isEqualTo(1)
        assertThat(send.clipData!!.getItemAt(0).uri.toString()).isEqualTo(item.contentUri)
        assertThat(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION).isNotEqualTo(0)
        assertThat(send.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION).isEqualTo(0)
        assertThat(send.getStringExtra(Intent.EXTRA_TEXT)).isNull()
        assertThat(send.hasExtra(Intent.EXTRA_TITLE)).isFalse()
    }

    @Test
    fun multipleItemsUseSendMultipleWithClipDataForEveryUri() {
        val service = service()
        val a = testItem("lm_1", "a.jpg", mime = "image/jpeg")
        val b = testItem("lm_2", "b.png", mime = "image/png", contentUri = "content://media/external/images/media/lm_2")
        val built = service.buildShareIntent(listOf(a, b)) as AndroidShareService.BuildResult.Ready
        assertThat(built.uriCount).isEqualTo(2)
        assertThat(built.mimeType).isEqualTo("image/*")
        val send = built.chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertThat(send.action).isEqualTo(Intent.ACTION_SEND_MULTIPLE)
        val streams = send.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)!!
        assertThat(streams.map { it.toString() }).containsExactly(a.contentUri, b.contentUri).inOrder()
        assertThat(send.clipData!!.itemCount).isEqualTo(2)
    }

    @Test
    fun mixedMimeTypesFallBackToWildcardAndCommonTypesStaySpecific() {
        val service = service()
        val photo = testItem("lm_1", "a.jpg", mime = "image/jpeg")
        val video = testItem("lm_2", "b.mp4", mime = "video/mp4")
        val mixed = service.buildShareIntent(listOf(photo, video)) as AndroidShareService.BuildResult.Ready
        assertThat(mixed.mimeType).isEqualTo("*/*")

        val unknown = testItem("lm_3", "c.bin", mime = null)
        val unknownResult = service.buildShareIntent(listOf(unknown)) as AndroidShareService.BuildResult.Ready
        assertThat(unknownResult.mimeType).isEqualTo("*/*")
    }

    @Test
    fun unavailableOrNonContentItemsAreNeverShared() {
        val service = service()
        val missing = testItem("lm_1", "missing.jpg", access = LocalAccessState.MISSING)
        assertThat(service.buildShareIntent(listOf(missing)))
            .isInstanceOf(AndroidShareService.BuildResult.Unavailable::class.java)

        val weird = testItem("lm_2", "file.jpg", contentUri = "file:///sdcard/secret.jpg")
        assertThat(service.buildShareIntent(listOf(weird)))
            .isInstanceOf(AndroidShareService.BuildResult.Unavailable::class.java)

        val noScheme = testItem("lm_3", "relative.jpg", contentUri = "/sdcard/photo.jpg")
        assertThat(service.buildShareIntent(listOf(noScheme)))
            .isInstanceOf(AndroidShareService.BuildResult.Unavailable::class.java)

        val ok = testItem("lm_4", "ok.jpg")
        val partial = service.buildShareIntent(listOf(missing, ok)) as AndroidShareService.BuildResult.Ready
        assertThat(partial.uriCount).isEqualTo(1)
        val excluded = missing.contentUri
        val send = partial.chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertThat(send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)!!.toString()).isNotEqualTo(excluded)
    }

    @Test
    fun launchMapsNoHandlerAndUnexpectedFailures() {
        var launched: Intent? = null
        val ok = service { launched = it }
        val built = ok.buildShareIntent(listOf(testItem("lm_1", "a.jpg"))) as AndroidShareService.BuildResult.Ready
        assertThat(ok.launch(built.chooser)).isEqualTo(AndroidShareService.LaunchResult.Launched)
        assertThat(launched).isNotNull()

        val noHandler = AndroidShareService(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
        ) { throw ActivityNotFoundException("none") }
        assertThat(noHandler.launch(built.chooser)).isEqualTo(AndroidShareService.LaunchResult.NoHandler)

        val failing = AndroidShareService(
            androidx.test.core.app.ApplicationProvider.getApplicationContext(),
        ) { throw IllegalStateException("boom") }
        assertThat(failing.launch(built.chooser)).isEqualTo(AndroidShareService.LaunchResult.Failed)
        assertThat(noHandler.share(listOf(testItem("x", "x.jpg")))).isEqualTo(AndroidShareService.LaunchResult.NoHandler)
        assertThat(noHandler.share(listOf(testItem("x", "x.jpg", access = LocalAccessState.MISSING))))
            .isEqualTo(AndroidShareService.LaunchResult.Failed)
    }
}
