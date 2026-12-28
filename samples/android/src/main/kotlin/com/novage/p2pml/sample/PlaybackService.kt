package com.novage.p2pml.sample

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Plays the stream in a media session, so that playback goes on with the screen locked or with
 * another app in front (specs/api.md, "Media3", "Background"). [Playback] has the player and the
 * engine, and lives as long as the service or until [play] replaces it; [MainActivity] only shows
 * them.
 */
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession

    override fun onCreate() {
        super.onCreate()
        val playback = Playback(this, settings)
        session =
            MediaSession.Builder(this, playback.player)
                .setSessionActivity(activityOf(settings))
                .build()
        Companion.playback = playback
        restart = ::replace
        playback.start()
    }

    // A tap on the media notification brings the sample's activity back. Its intent has the run's
    // extras, so that a new activity sets the same settings again.
    private fun activityOf(settings: Settings): PendingIntent {
        val activity =
            Intent(this, MainActivity::class.java)
                .putExtras(settings.toExtras())
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(
            this,
            0,
            activity,
            // The extras of this run, not of an earlier one.
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    // The session stays, and with it the notification and the connection of the activity.
    @OptIn(UnstableApi::class)
    private fun replace(settings: Settings) {
        val old = playback
        val new = Playback(this, settings)
        session.player = new.player
        session.setSessionActivity(activityOf(settings))
        playback = new
        // Before the new one starts: else the two are peers of each other in one swarm.
        old?.release()
        new.start()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    // Media3 asks Android to start the service again after its process dies, with no intent:
    // it would then play by itself, with the default settings in place of the run's.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    // A swipe of the sample out of the recent apps stops it, also while it plays: Media3's default
    // plays on. pauseAllPlayersAndStopSelf is one of Media3's unstable APIs.
    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) = pauseAllPlayersAndStopSelf()

    override fun onDestroy() {
        restart = null
        session.release()
        playback?.release()
        playback = null
        super.onDestroy()
    }

    /** What connects the activity and the service: both are in one process, on its main thread. */
    companion object {
        /** The settings of what plays, or of the next start of the service. */
        var settings = Settings(Intent())
            private set

        private var restart: ((Settings) -> Unit)? = null

        /** What plays, or null when the service does not run. */
        var playback: Playback? = null
            private set

        /** Plays with [settings]: now when the service runs, else when it starts. */
        fun play(settings: Settings) {
            this.settings = settings
            restart?.invoke(settings)
        }
    }
}
