package dev.idev.studio

import android.view.WindowManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONObject

@Composable
fun Editor.AccountUi(app: Studio, device: String?, saved: Provision.Saved?) {
    val auth = app.provision
    var signingIn by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val prompt = auth.question
    val usable = saved?.usable(device) == true
    Text("Automatic signing", style = MaterialTheme.typography.titleMedium)
    Text(
        if (device.isNullOrEmpty()) "Uses the devices already registered with your Apple team."
        else "Paired iPhone · …${device.takeLast(4)}"
    )
    if (saved != null) {
        if (saved.email.isNotBlank()) Text("Signing identity · ${saved.email}")
        Text(
            "Team ${saved.team} · Expires ${saved.until.atZone(java.time.ZoneId.systemDefault()).toLocalDate()}"
        )
        if (!usable) Text("Refresh your profile to sign for this device.")
    } else Text("Studio gets your development certificate and provisioning profile from Apple.")
    if (usable && app.artifact == app.unsigned) {
        Button(
            { app.runJob("Signing…") { auth.useSaved(device) } },
            Modifier.fillMaxWidth(),
            enabled = !app.busy,
        ) {
            Text("Sign with saved identity")
        }
    }
    val valid =
        app.bundle.length <= 155 && app.bundle.matches(Regex("[A-Za-z0-9-]+([.][A-Za-z0-9-]+)+"))
    if (!valid) Text("Enter a valid bundle identifier in Source first.")
    Button({ signingIn = true }, Modifier.fillMaxWidth(), enabled = !app.busy && valid) {
        Text(if (saved == null) "Sign in with Apple Account" else "Refresh with Apple Account")
    }
    if (app.artifact == null)
        Text(
            if (usable) "Build & sign in Source will reuse this profile."
            else "You can prepare signing now and build your app later."
        )
    if (auth.active) TextButton({ auth.cancel() }) { Text("Cancel provisioning") }
    TextButton({ clearing = true }, enabled = !app.busy) { Text("Clear local signing keys") }
    if (clearing)
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Clear local keys?") },
            text = {
                Text(
                    "This removes all saved identities and profiles. The next sign-in may need a new certificate. This does not revoke certificates at Apple."
                )
            },
            confirmButton = {
                TextButton({
                    auth.forget()
                    clearing = false
                }) {
                    Text("Clear")
                }
            },
            dismissButton = { TextButton({ clearing = false }) { Text("Cancel") } },
        )
    if (signingIn || prompt != null)
        DisposableEffect(Unit) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
        }
    if (signingIn) {
        val form = remember { AppleLogin(app.accounts, saved?.email.orEmpty()) }
        AlertDialog(
            onDismissRequest = { signingIn = false },
            title = { Text("Apple development signing") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "This unofficial client uses isideload to sign in to Apple. Its Anisette helper at ani.iloader.app receives provisioning data and a random identifier. The helper does not receive your password."
                    )
                    AccountFields(app, form, !app.busy)
                    Text("You’ll choose a team before registration.")
                }
            },
            dismissButton = { TextButton({ signingIn = false }) { Text("Cancel") } },
            confirmButton = {
                Button(
                    {
                        signingIn = false
                        val user = form.user
                        val save = form.save
                        auth.signingEmail = user
                        app.runJob("Signing in as $user…") {
                            val secret = form.secret()
                            val result = auth.sign(user, secret, device.orEmpty())
                            form.complete(user, secret, save)
                            result
                        }
                    },
                    enabled =
                        !app.busy &&
                            form.ready &&
                            app.bundle.matches(Regex("[A-Za-z0-9-]+([.][A-Za-z0-9-]+)+")),
                ) {
                    Text("Sign in")
                }
            },
        )
    }
    if (prompt != null)
        key(prompt) {
            val event = prompt.event
            val verify = event.getString("event") == "verify"
            var code by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { prompt.answer.complete("null") },
                title = { Text(if (verify) "Apple verification" else "Register with Apple") },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Apple Account · ${auth.signingEmail}")
                        if (verify) {
                            if (event.optBoolean("retry"))
                                Text("Verification failed. Try another code or delivery option.")
                            OutlinedTextField(
                                code,
                                { code = it.filter(Char::isDigit).take(6) },
                                label = { Text("Six-digit code") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                            )
                            TextButton({
                                prompt.answer.complete(JSONObject().put("devices", true).toString())
                            }) {
                                Text("Send to trusted devices")
                            }
                            val phones = event.getJSONArray("sms")
                            repeat(phones.length()) {
                                val phone = phones.getJSONObject(it)
                                TextButton({
                                    prompt.answer.complete(
                                        JSONObject().put("sms", phone.getInt("id")).toString()
                                    )
                                }) {
                                    Text("Text number ending in ${phone.optString("suffix")}")
                                }
                            }
                        } else {
                            Text(
                                (if (device.isNullOrEmpty()) "Use your team’s registered devices."
                                else "Register iPhone …${device.takeLast(4)} if needed.") +
                                    " Choosing a team authorizes registration of ${app.bundle}, a development certificate if needed, and profile download. This uses team quotas. No certificate will be revoked."
                            )
                            val teams = event.getJSONArray("teams")
                            repeat(teams.length()) {
                                val team = teams.getJSONObject(it)
                                OutlinedButton(
                                    {
                                        prompt.answer.complete(
                                            JSONObject.quote(team.getString("id"))
                                        )
                                    },
                                    Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        team.optString("name", "Team") +
                                            " · " +
                                            team.getString("id")
                                    )
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    if (verify)
                        Button(
                            { prompt.answer.complete(JSONObject().put("code", code).toString()) },
                            enabled = code.length == 6,
                        ) {
                            Text("Verify")
                        }
                },
                dismissButton = {
                    TextButton({ prompt.answer.complete("null") }) { Text("Cancel") }
                },
            )
        }
}
