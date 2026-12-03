package com.mekha.pos

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mekha.app.App
import com.mekha.app.AppDirs

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppDirs.data = filesDir.absolutePath
        setContent { App() }
    }
}
