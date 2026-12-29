package com.example.ui.components

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

fun extractYouTubeVideoId(url: String): String? {
    val trimmed = url.trim()
    val patterns = listOf(
        Regex("""youtu\.be/([a-zA-Z0-9_-]{11})"""),
        Regex("""[?&]v=([a-zA-Z0-9_-]{11})"""),
        Regex("""youtube\.com/embed/([a-zA-Z0-9_-]{11})"""),
        Regex("""youtube\.com/shorts/([a-zA-Z0-9_-]{11})""")
    )
    for (p in patterns) {
        val m = p.find(trimmed)
        if (m != null) return m.groupValues[1]
    }
    if (Regex("""^[a-zA-Z0-9_-]{11}$""").matches(trimmed)) return trimmed
    return null
}

private fun isAllowedYouTubeHost(uri: Uri): Boolean {
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" ||
        host.endsWith(".youtube-nocookie.com") ||
        host == "youtu.be" ||
        host.endsWith(".googlevideo.com") ||
        host.endsWith(".ytimg.com")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeEmbedDialog(
    youtubeUrl: String,
    onDismiss: () -> Unit
) {
    val videoId = extractYouTubeVideoId(youtubeUrl)
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp)),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reproductor oficial de YouTube",
                        style = MaterialTheme.typography.titleMedium
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_youtube_dialog")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Cerrar reproductor")
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (videoId == null) {
                    Text(
                        text = "No se pudo identificar el ID del vídeo en la URL proporcionada.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    val embedHtml = """
                        <!DOCTYPE html>
                        <html><body style="margin:0;background:#000;">
                        <iframe width="100%" height="100%"
                          src="https://www.youtube-nocookie.com/embed/$videoId?playsinline=1"
                          frameborder="0" allowfullscreen
                          allow="accelerometer; autoplay; clipboard-write; encrypted-media; gyroscope; picture-in-picture">
                        </iframe>
                        </body></html>
                    """.trimIndent()
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(12.dp)),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                webChromeClient = WebChromeClient()
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return true
                                        return !isAllowedYouTubeHost(uri)
                                    }
                                }
                                loadDataWithBaseURL(
                                    "https://www.youtube-nocookie.com",
                                    embedHtml,
                                    "text/html",
                                    "utf-8",
                                    null
                                )
                                webViewRef = this
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Reproducción oficial incrustada en dominio privado. Sin descarga ni extracción de audio.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
