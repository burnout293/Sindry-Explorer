package io.github.burnout293.explorer.view

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.burnout293.explorer.R
import io.github.burnout293.explorer.data.Place
import io.github.burnout293.explorer.files.Entry
import io.github.burnout293.explorer.ui.PillButton
import java.io.File
import java.io.IOException

/** Old Flash animations, played by Ruffle inside the app. They get no access to the network nor to other files. */
@Composable
fun FlashView(place: Place, entry: Entry) {
    var web by remember { mutableStateOf<WebView?>(null) }
    ViewFrame(place, entry, controls = { PillButton("Relancer", glyph = R.drawable.g_rotate_ccw) { web?.reload() } }) {
        WithFile(place, entry) { file ->
            // Without the clip, the web view may paint over the title.
            AndroidView({ context -> player(WebView(context), file).also { web = it } }, Modifier.fillMaxSize().clipToBounds(), onRelease = { it.destroy() })
            LifecycleResumeEffect(Unit) {
                web?.onResume()
                onPauseOrDispose { web?.onPause() }
            }
        }
    }
}

private const val HOME = "https://flash.invalid/"

// The best renderer of Ruffle stops dead on graphics chips with few uniforms, which many phones have: they get the lighter one.
private const val PAGE = """<!DOCTYPE html><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<style>html,body{margin:0;height:100%;background:#000}ruffle-player{width:100%;height:100%}</style>
<script>let few=1;try{const g=document.createElement("canvas").getContext("webgl2");few=g.getParameter(g.MAX_VERTEX_UNIFORM_VECTORS)<=256}catch(e){}
window.RufflePlayer={config:{preferredRenderer:few?"webgl":undefined,publicPath:"ruffle/",autoplay:"on",unmuteOverlay:"hidden",letterbox:"on",allowNetworking:"none",openUrlMode:"deny",contextMenu:"off",splashScreen:false,warnOnUnsupportedContent:false}}</script>
<script src="ruffle/ruffle.js"></script>
<script>onload=()=>{const p=RufflePlayer.newest().createPlayer();document.body.append(p);const o={url:"film.swf"};p.ruffle?p.ruffle().load(o):p.load(o)}</script>"""

@SuppressLint("SetJavaScriptEnabled")
private fun player(web: WebView, file: File): WebView = web.apply {
    settings.javaScriptEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mediaPlaybackRequiresUserGesture = false
    setBackgroundColor(android.graphics.Color.BLACK)
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

        // Everything is answered here: nothing ever leaves the phone.
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
            val path = request.url.path.orEmpty().trimStart('/')
            return try {
                when {
                    !request.url.toString().startsWith(HOME) -> missing()
                    path.isEmpty() -> WebResourceResponse("text/html", "utf-8", PAGE.byteInputStream())
                    path == "film.swf" -> WebResourceResponse("application/x-shockwave-flash", null, file.inputStream())
                    path.startsWith("ruffle/") && ".." !in path -> WebResourceResponse(if (path.endsWith(".wasm")) "application/wasm" else "text/javascript", null, context.assets.open(path))
                    else -> missing()
                }
            } catch (_: IOException) {
                missing()
            }
        }
    }
    loadUrl(HOME)
}

private fun missing() = WebResourceResponse("text/plain", null, 404, "Not Found", emptyMap(), "".byteInputStream())
