package com.mekha.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mekha.ffi.SecretStore
import com.mekha.ffi.addSatang
import com.mekha.ffi.dbAppendAndCount
import com.mekha.ffi.fetchBtcThb
import com.mekha.ffi.secretRoundtrip

private class MemorySecretStore : SecretStore {
    private val map = mutableMapOf<String, String>()
    override fun put(key: String, value: String) { map[key] = value }
    override fun get(key: String): String? = map[key]
}

@Composable
fun App() {
    var rate by remember { mutableStateOf("FFI_RATE pending") }
    LaunchedEffect(Unit) {
        rate = runCatching { "FFI_RATE ok ${fetchBtcThb()}" }.getOrElse { "FFI_RATE error ${it.message}" }
    }
    val sum = remember { "FFI_ADD ${addSatang(150, 250)}" }
    val secret = remember { "FFI_SECRET ${secretRoundtrip(MemorySecretStore(), "k", "mekha")}" }
    val rows = remember {
        runCatching { "FFI_DB rows=${dbAppendAndCount("${AppDirs.data}/spike.db", "launch")}" }
            .getOrElse { "FFI_DB error ${it.message}" }
    }
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(sum, secret, rows, rate).forEach {
                println(it)
                Text(it, style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}
