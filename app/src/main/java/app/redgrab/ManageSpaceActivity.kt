package app.redgrab

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.redgrab.ui.RedGrabTheme

/**
 * What Android's settings open in place of their one-tap "Clear storage" for this app. Clearing
 * storage would delete every clip kept inside the app, so it is offered here behind a warning and
 * a second confirmation. It shows no clip, no name and no count.
 *
 * With the app lock or SFW mode on, the phone's unlock is asked for before anything is deleted. Both steps are on this
 * one screen (no dialog), and a tap that reaches it through another app's window drawn on top is not taken.
 */
class ManageSpaceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.filterTouchesWhenObscured = true
        val clear = { getSystemService(ActivityManager::class.java).clearApplicationUserData(); Unit }
        val guarded = library.prefs.let { it.appLock || it.sfw }
        setContent {
            RedGrabTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var confirm by remember { mutableStateOf(false) }
                    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        if (confirm) {
                            Text("Delete everything?", style = MaterialTheme.typography.titleLarge)
                            Text("All clips kept inside the app, your sign-ins and settings are removed. This can't be undone.",
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
                            Button(onClick = { confirm = false }) { Text("Cancel") }
                            OutlinedButton(onClick = { if (guarded) AppLock.ask(this@ManageSpaceActivity, "Delete everything") { ok -> if (ok) clear() } else clear() },
                                modifier = Modifier.padding(top = 8.dp)) { Text("Delete everything") }
                        } else {
                            Text("RedGrab storage", style = MaterialTheme.typography.titleLarge)
                            Text("Clearing storage deletes every clip kept inside the app, your sign-ins and settings. Export the clips first.",
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp))
                            // Into the app's own task, not on top of Android's settings.
                            Button(onClick = {
                                packageManager.getLaunchIntentForPackage(packageName)?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                finish()
                            }) { Text("Open RedGrab") }
                            OutlinedButton(onClick = { confirm = true }, modifier = Modifier.padding(top = 8.dp)) { Text("Clear storage") }
                        }
                    }
                }
            }
        }
    }
}
