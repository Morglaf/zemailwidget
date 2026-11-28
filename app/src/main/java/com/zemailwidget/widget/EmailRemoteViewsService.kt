package com.zemailwidget.widget

import android.content.Intent
import android.widget.RemoteViewsService

class EmailRemoteViewsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        return EmailRemoteViewsFactory(applicationContext, intent)
    }
}
