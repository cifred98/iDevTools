package dev.idev.studio

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.json.JSONObject

// Separate key and preferences keep signing profile cleanup independent of account removal.
class AppleAccounts(app: Studio) {
    private val vault = AccountVault(app, "apple-accounts")

    private fun records() = JSONObject(vault.read("accounts") ?: "{}")

    var names by mutableStateOf<List<String>>(emptyList())
        private set

    var unavailable by mutableStateOf(false)
        private set

    init {
        runCatching { names = records().keys().asSequence().toList() }
            .onFailure { unavailable = true }
    }

    fun password(email: String): String = records().getString(email)

    @Synchronized
    fun save(email: String, password: String) {
        require(email.isNotBlank() && password.isNotEmpty())
        val data = records().put(email, password)
        check(vault.store("accounts", data.toString())) { "Could not save credentials" }
        names = data.keys().asSequence().toList()
    }

    @Synchronized
    fun forget(email: String) {
        val data = records()
        data.remove(email)
        check(vault.store("accounts", data.toString())) { "Could not remove credentials" }
        names = names - email
    }
}

class AppleLogin(private val accounts: AppleAccounts, preferred: String = "") {
    var selected by
        mutableStateOf(
            preferred.takeIf { it in accounts.names }
                ?: accounts.names.singleOrNull()?.takeIf { preferred.isEmpty() }
        )
    var email by mutableStateOf(if (selected == null) preferred else "")
    var password by mutableStateOf("")
    var save by mutableStateOf(false)
    val user
        get() = selected ?: email.trim().lowercase()

    val ready
        get() = user.isNotBlank() && (selected != null || password.isNotEmpty())

    fun choose(name: String?) {
        selected = name
        email = ""
        password = ""
        save = false
    }

    fun secret() = selected?.let { accounts.password(it) } ?: password

    fun complete(user: String, secret: String, remember: Boolean) {
        password = ""
        if (remember) {
            accounts.save(user, secret)
            choose(user)
        }
    }
}

@Composable
fun AccountFields(app: Studio, form: AppleLogin, enabled: Boolean) {
    val accounts = app.accounts
    var confirm by remember { mutableStateOf<String?>(null) }
    val selected = form.selected
    if (accounts.unavailable) Text("Saved accounts are unavailable. Sign in manually.")
    if (selected != null) {
        Text("Using saved Apple Account", style = MaterialTheme.typography.labelLarge)
        Text(selected, style = MaterialTheme.typography.titleMedium)
        TextButton({ form.choose(null) }, enabled = enabled) { Text("Use another account") }
        Row {
            TextButton(
                {
                    form.choose(null)
                    form.email = selected
                    form.save = true
                },
                enabled = enabled,
            ) {
                Text("Update password")
            }
            TextButton({ confirm = selected }, enabled = enabled) { Text("Forget") }
        }
    } else {
        for (name in accounts.names) OutlinedButton(
            { form.choose(name) },
            Modifier.fillMaxWidth(),
            enabled = enabled,
        ) {
            Text(name)
        }
        OutlinedTextField(
            form.email,
            { form.email = it },
            Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            label = { Text("Apple Account") },
        )
        OutlinedTextField(
            form.password,
            { form.password = it },
            Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(form.save, { form.save = it }, enabled = enabled && !accounts.unavailable)
            Text("Save for Store and Signing on this device")
        }
    }
    Text(
        "Saved passwords are encrypted with Android Keystore. Apple may request a new verification code.",
        style = MaterialTheme.typography.bodySmall,
    )
    confirm?.let { name ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Forget $name?") },
            text = {
                Text(
                    "Remove this password from Store and Signing and end its Store session. Existing signing keys and profiles stay on this device."
                )
            },
            confirmButton = {
                TextButton({
                    confirm = null
                    app.runJob("Removing account…") {
                        accounts.forget(name)
                        if (app.store.account == name) app.store.close()
                        form.choose(null)
                        "Saved password removed"
                    }
                }) {
                    Text("Forget")
                }
            },
            dismissButton = { TextButton({ confirm = null }) { Text("Cancel") } },
        )
    }
}
