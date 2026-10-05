package com.happycodelucky.mdns

internal actual fun platformName(): String = "Android ${android.os.Build.VERSION.SDK_INT}"
