package com.mekha.app.ui

import com.mekha.ffi.MekhaException

/** What to show the cashier. The generated `message` is "reason=…", which is for logs. */
val MekhaException.text: String
    get() = when (this) {
        is MekhaException.Invalid -> reason
        is MekhaException.Database -> "บันทึกข้อมูลไม่สำเร็จ: $reason"
    }
