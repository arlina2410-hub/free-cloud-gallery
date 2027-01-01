package com.fcg.app.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.fcg.core.model.LocalAccessState
import com.fcg.core.model.LocalMediaItem

/**
 * Builds Android share intents for local media using readable content URIs only. No file:// URI,
 * no copied file, no extra text metadata, and read-only temporary grants.
 */
class AndroidShareService(
    context: Context,
    private val starter: (Intent) -> Unit = { intent -> context.startActivity(intent) },
) {
    sealed interface BuildResult {
        data class Ready(val chooser: Intent, val uriCount: Int, val mimeType: String) : BuildResult
        data class Unavailable(val excludedCount: Int) : BuildResult
    }

    sealed interface LaunchResult {
        data object Launched : LaunchResult
        data object NoHandler : LaunchResult
        data object Failed : LaunchResult
    }

    fun buildShareIntent(items: List<LocalMediaItem>): BuildResult {
        val shareable = items.mapNotNull { item ->
            if (item.accessState != LocalAccessState.ACCESSIBLE) return@mapNotNull null
            val uri = parseContentUri(item.contentUri) ?: return@mapNotNull null
            item to uri
        }
        val excluded = items.size - shareable.size
        if (shareable.isEmpty()) return BuildResult.Unavailable(excluded)
        val uris = shareable.map { it.second }
        val mimeType = commonMimeType(shareable.map { it.first.mimeType })
        val send = Intent().apply {
            if (uris.size == 1) {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_STREAM, uris.single())
            } else {
                action = Intent.ACTION_SEND_MULTIPLE
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            }
            type = mimeType
            clipData = ClipData.newRawUri(SHARE_CLIP_LABEL, uris.first()).apply {
                for (index in 1 until uris.size) addItem(ClipData.Item(uris[index]))
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Explicitly deny write grants even though none are requested.
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(send, SHARE_CHOOSER_TITLE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return BuildResult.Ready(chooser = chooser, uriCount = uris.size, mimeType = mimeType)
    }

    fun share(items: List<LocalMediaItem>): LaunchResult = when (val built = buildShareIntent(items)) {
        is BuildResult.Unavailable -> LaunchResult.Failed
        is BuildResult.Ready -> launch(built.chooser)
    }

    fun launch(chooser: Intent): LaunchResult = try {
        starter(chooser)
        LaunchResult.Launched
    } catch (_: ActivityNotFoundException) {
        LaunchResult.NoHandler
    } catch (_: Exception) {
        LaunchResult.Failed
    }

    private fun parseContentUri(raw: String?): Uri? {
        val value = raw?.takeIf { it.isNotBlank() } ?: return null
        val uri = try {
            Uri.parse(value)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme != "content") return null
        if (uri.authority.isNullOrBlank()) return null
        return uri
    }

    private fun commonMimeType(mimes: List<String?>): String {
        val distinct = mimes.mapNotNull { it?.takeIf(String::isNotBlank) }.distinct()
        if (distinct.size == 1 && mimes.none { it.isNullOrBlank() }) return distinct.single()
        if (mimes.isNotEmpty() && mimes.all { it?.startsWith("image/", ignoreCase = true) == true }) {
            return "image/*"
        }
        if (mimes.isNotEmpty() && mimes.all { it?.startsWith("video/", ignoreCase = true) == true }) {
            return "video/*"
        }
        return "*/*"
    }

    companion object {
        const val SHARE_CHOOSER_TITLE = "Share media"
        private const val SHARE_CLIP_LABEL = "FCG media"
    }
}
