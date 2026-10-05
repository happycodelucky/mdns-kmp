/*
 * mdns — Android sample: a live list of nearby services.
 *
 * Browses a handful of common types through the library's NsdManager backend and
 * renders the registry as it changes — a manual end-to-end check on a device or
 * emulator.
 */
package com.happycodelucky.mdns.example.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.happycodelucky.mdns.browser.MdnsBrowser
import com.happycodelucky.mdns.ServiceTransport
import com.happycodelucky.mdns.ServiceType

private val BROWSED_TYPES =
    setOf(
        ServiceType("_airplay", ServiceTransport.Tcp),
        ServiceType("_companion-link", ServiceTransport.Tcp),
        ServiceType("_googlecast", ServiceTransport.Tcp),
        ServiceType("_androidtvremote2", ServiceTransport.Tcp),
    )

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    BrowserScreen()
                }
            }
        }
    }
}

@Composable
private fun BrowserScreen() {
    val context = LocalContext.current.applicationContext
    val browser = remember { MdnsBrowser(context) }
    DisposableEffect(browser) { onDispose { browser.close() } }
    LaunchedEffect(browser) { browser.browse(BROWSED_TYPES) }
    val services by browser.services.collectAsStateWithLifecycle()

    LazyColumn(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        item { Text("${services.size} services", style = MaterialTheme.typography.titleLarge) }
        items(services.values.sortedWith(compareBy({ it.name }, { it.type.toString() })), key = { it.key }) { service ->
            Column(modifier = Modifier.padding(vertical = 8.dp)) {
                Text(service.name, style = MaterialTheme.typography.titleMedium)
                Text("${service.type}  ${service.preferredAddress}:${service.port}", style = MaterialTheme.typography.bodyMedium)
                Text(service.txt.entries.joinToString(" ") { "${it.key}=${it.value}" }, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }
    }
}
