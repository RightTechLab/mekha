package com.mekha.ios

import androidx.compose.ui.window.ComposeUIViewController
import com.mekha.app.App
import com.mekha.app.KeychainSecrets

fun ViewController() = ComposeUIViewController { App(KeychainSecrets()) }
