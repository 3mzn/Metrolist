package com.metrolist.music.playback

import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.session.MediaNotification

// Dismissing the paused notification sends a background stop; promoting it would post the notification again.
// ACTION_ALARM_TRIGGER is included because the alarm receiver starts this service as a foreground service.
internal fun requiresPlaybackForegroundStart(intent: Intent?): Boolean =
    intent != null &&
        (intent.action == Intent.ACTION_MEDIA_BUTTON ||
            intent.action == null ||
            intent.action == MusicService.ACTION_ALARM_TRIGGER) &&
        !intent.getBooleanExtra(MediaNotification.NOTIFICATION_DISMISSED_EVENT_KEY, false)

internal fun shouldReconcilePlaybackServiceStart(
    intent: Intent?,
    player: Player?,
): Boolean =
    player?.currentMediaItem == null || player.playbackState == Player.STATE_IDLE ||
        (intent?.action == Intent.ACTION_MEDIA_BUTTON && !player.playWhenReady)
