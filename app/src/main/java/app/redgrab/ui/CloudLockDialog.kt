package app.redgrab.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.redgrab.CloudLock
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.closeCloudPassword
import app.redgrab.giveCloudPassword

/** Asks for the cloud's password: twice for a new one, with what setting it means; once for one that is there. */
@Composable
internal fun CloudLockDialog(vm: MainViewModel, at: CloudLock) {
    // Not kept across a restart of the app: a password is written down nowhere.
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    val new = at.step == CloudLock.Step.New
    val wrong = if (new && first.isNotEmpty()) CloudLock.wrong(first) else null
    @Composable fun Field(value: String, label: String, error: String?, onChange: (String) -> Unit) = OutlinedTextField(
        value, onChange, singleLine = true, label = { Text(label) }, enabled = !at.busy, isError = error != null, supportingText = error?.let { { Text(it) } },
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = { IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Default.VisibilityOff else Icons.Default.Visibility, if (shown) "Hide" else "Show") } },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    AlertDialog(
        onDismissRequest = { vm.closeCloudPassword() },
        title = { Text(when (at.step) { CloudLock.Step.Looking -> "Encryption"; CloudLock.Step.New -> "Set a password"; CloudLock.Step.Type -> "Type the password"; CloudLock.Step.Check -> "Check the password" }) },
        text = {
            Column {
                if (at.step == CloudLock.Step.Looking && at.error == null) CircularProgressIndicator(Modifier.padding(16.dp))
                if (new) {
                    Text("It can't be recovered. Without it and this phone, the cloud copies are lost.")
                    if (at.plain > 0) Text("What is there now (%,d files and lists, %s) goes up again encrypted, over Wi-Fi. Then the unencrypted copies are removed.".format(at.plain, Format.size(at.bytes)),
                        modifier = Modifier.padding(top = 8.dp))
                }
                if (at.step == CloudLock.Step.Type) Text("This folder is encrypted.")
                if (at.step != CloudLock.Step.Looking) Field(first, "Password", wrong) { first = it }
                if (new) Field(second, "Again", if (second.isNotEmpty() && second != first) "Not the same." else null) { second = it }
                at.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            if (at.step != CloudLock.Step.Looking) TextButton(onClick = { vm.giveCloudPassword(first) }, enabled = !at.busy && first.isNotEmpty() && (!new || (wrong == null && first == second))) {
                Text(if (at.busy) "Checking…" else when (at.step) { CloudLock.Step.New -> "Set"; CloudLock.Step.Type -> "Use"; else -> "Check" })
            }
        },
        dismissButton = { TextButton(onClick = { vm.closeCloudPassword() }, enabled = !at.busy) { Text("Cancel") } },
    )
}
