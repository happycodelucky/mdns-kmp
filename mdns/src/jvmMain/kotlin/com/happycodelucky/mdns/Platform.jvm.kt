package com.happycodelucky.mdns

internal actual fun platformName(): String = "JVM ${System.getProperty("java.version")}"
