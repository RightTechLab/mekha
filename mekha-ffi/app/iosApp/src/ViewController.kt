package com.mekha.ios

import androidx.compose.ui.window.ComposeUIViewController
import com.mekha.app.App
import com.mekha.app.IosFiles
import com.mekha.app.KeychainSecrets

fun ViewController() = IosFiles().let { files -> ComposeUIViewController { App(KeychainSecrets(), files) } }
