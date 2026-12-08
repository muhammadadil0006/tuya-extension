package com.powerwatch

import android.app.Application
import com.powerwatch.cloud.CloudCredentials
import com.powerwatch.data.AppDatabase
import com.powerwatch.data.Repository
import com.powerwatch.data.Settings

class PowerWatchApp : Application() {
    val db by lazy { AppDatabase.create(this) }
    val repo by lazy { Repository(db) }
    val settings by lazy { Settings(this) }
    val cloud by lazy { CloudCredentials(this) }
}
