/*
 * mdns — JVM CLI sample.
 *
 * Constructs the library's public API and prints the result. Replace the body
 * with a real harness for your library once the template is rendered.
 *
 * Run: mise run build:jvm && ./gradlew :jvm-cli:run
 */
package com.happycodelucky.mdns.cli

import com.happycodelucky.mdns.Greeter

fun main() {
    println(Greeter().greet())
}
