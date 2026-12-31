package com.example.island

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

// Music access plus calls, alerts and live progress
class MusicListener : NotificationListenerService() {
    override fun onListenerConnected() {
        live = this
        IslandService.instance?.listenerReady()
    }

    override fun onListenerDisconnected() {
        live = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        IslandService.instance?.onNote(sbn, true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandService.instance?.onNoteRemoved(sbn.key)
    }

    companion object {
        var live: MusicListener? = null
    }
}
