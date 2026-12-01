package app.redgrab.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PublicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.redgrab.MainViewModel
import app.redgrab.changeOnlineMode
import app.redgrab.onlineNow

/**
 * The Online switch of the top bar. On: what sites have is shown with what is saved. Off: only what
 * is saved. Without a connection or in SFW mode it shows as off, whatever it is set to, and says why.
 */
@Composable
fun OnlineSwitch(vm: MainViewModel) {
    val on = vm.onlineNow
    Switch(
        checked = on,
        // Set to on but out of use (no connection, SFW mode): a tap says why instead of switching it off unseen.
        onCheckedChange = { vm.changeOnlineMode(!on) },
        thumbContent = {
            Icon(if (on) Icons.Default.Public else if (vm.onlineMode && vm.offline) Icons.Default.CloudOff else Icons.Default.PublicOff, null, Modifier.size(14.dp))
        },
        modifier = Modifier.scale(0.82f).semantics { contentDescription = if (on) "Online mode on" else "Online mode off" },
    )
}
