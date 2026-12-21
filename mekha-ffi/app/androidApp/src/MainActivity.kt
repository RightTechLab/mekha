package com.mekha.pos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mekha.app.App
import com.mekha.app.AppDirs
import com.mekha.app.CrashLog
import com.mekha.app.ExpoSecureStore
import com.mekha.app.KeystoreSecrets

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDirs.data = filesDir.absolutePath
        CrashLog.install(packageManager.getPackageInfo(packageName, 0).versionName ?: "?", devBuild = packageName.endsWith(".dev"))
        ExpoSecureStore.context = applicationContext
        val secrets = KeystoreSecrets(applicationContext)
        val files = AndroidFiles(this)
        setContent { App(secrets, files) }
    }
}
