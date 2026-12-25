package onl.schick.dogear

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.URL

// Memory only: Spotify content is not stored. A 300 pixel cover takes about 350 KB.
private val covers = LruCache<String, ImageBitmap>(50)

/** Spotify's design rules: never crop, cover or tint artwork; 4 dp corners, 8 dp when large. */
@Composable
fun Cover(url: String?, size: Dp, modifier: Modifier = Modifier) {
    val image by produceState(url?.let(covers::get), url) {
        value = url?.let { covers.get(it) ?: loadCover(it) }
    }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(if (size > 80.dp) 8.dp else 4.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        // The title is always shown next to the cover, so it needs no description.
        image?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}

/** Null without a connection; the placeholder stays. */
private suspend fun loadCover(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
    try {
        val bytes = downloadCover(url)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.also { covers.put(url, it) }
    } catch (_: IOException) {
        null
    }
}

/** Blocks, so not on the main thread. */
fun downloadCover(url: String): ByteArray {
    val connection = URL(url).openConnection().apply {
        connectTimeout = 15_000
        readTimeout = 15_000
    }
    return connection.getInputStream().use { it.readBytes() }
}
