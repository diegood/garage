package com.github.diegood.aatest

import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.session.MediaSessionCompat
import androidx.media.MediaBrowserServiceCompat

/** App multimedia minima de diagnostico: no reproduce nada, solo lista un elemento. */
class TestMediaService : MediaBrowserServiceCompat() {
    private lateinit var session: MediaSessionCompat

    override fun onCreate() {
        super.onCreate()
        session = MediaSessionCompat(this, "AaTestE")
        sessionToken = session.sessionToken
    }

    override fun onDestroy() {
        session.release()
        super.onDestroy()
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        if (rootHints?.getBoolean(BrowserRoot.EXTRA_RECENT) == true) return null
        return BrowserRoot("root", null)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        val item = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder().setMediaId("ok").setTitle("Funciona: AA Test E").build(),
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
        result.sendResult(if (parentId == "root") mutableListOf(item) else mutableListOf())
    }
}
