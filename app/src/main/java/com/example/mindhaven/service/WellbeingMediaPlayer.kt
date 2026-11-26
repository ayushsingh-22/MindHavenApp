package com.example.mindhaven.service

import android.content.*
import android.os.IBinder
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import com.example.mindhaven.model.SoundItem
import com.example.mindhaven.viewmodel.WellbeingPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import javax.inject.Inject

@androidx.annotation.OptIn(UnstableApi::class)
class WellbeingMediaPlayer @Inject constructor(@ApplicationContext private val context: Context): WellbeingPlayer {
    override var onEnd: (() -> Unit)? = null
    override var onError: (() -> Unit)? = null
    private var service: MusicService? = null
    private var ready=CompletableDeferred<MusicService>()
    private var bound=false
    private var active=false
    private var generation=0
    private val listener=object: Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            if(active && state==Player.STATE_ENDED) { active=false; onEnd?.invoke() }
            if(active && state==Player.STATE_IDLE) { active=false; onError?.invoke() }
        }
        override fun onPlayerError(error: PlaybackException) { if(active) { active=false; onError?.invoke() } }
    }
    private val connection=object: ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s=(binder as MusicService.LocalBinder).getService()
            service=s; s.player.addListener(listener); ready.complete(s)
        }
        override fun onServiceDisconnected(name: ComponentName?) { service=null; ready=CompletableDeferred(); if(active) { active=false; onError?.invoke() } }
    }
    override suspend fun play(url: String, title: String) {
        val attempt=++generation
        if(!bound) {
            bound=context.bindService(Intent(context,MusicService::class.java),connection,Context.BIND_AUTO_CREATE)
            check(bound) { "Playback service unavailable" }
        }
        val s=ready.await()
        if(attempt!=generation) return
        active=true
        s.playSound(SoundItem(0,title,"",url),false)
    }
    override fun stop() { generation++; active=false; service?.stopSound(); service?.player?.clearMediaItems() }
    override fun release() { stop(); service?.player?.removeListener(listener); if(bound) context.unbindService(connection); bound=false; service=null }
}
