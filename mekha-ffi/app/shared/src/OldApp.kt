package com.mekha.app

import com.mekha.ffi.OldApp

/** What the Expo app left on this device (plan 8.2 and 8.3): its database file and its expo-secure-store values. */
expect fun findOldApp(): OldApp

/** The Expo app's keys in expo-secure-store. */
internal object OldKeys {
    const val OWNER_PIN = "mekha.owner_pin_hash"
    const val CASHIER_PIN = "mekha.cashier_pin_hash"
    const val PROMPTPAY = "mekha.promptpay_id"
    const val LIGHTNING = "mekha.ln_address"
}
