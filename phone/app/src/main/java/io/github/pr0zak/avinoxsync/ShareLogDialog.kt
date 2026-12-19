package io.github.pr0zak.avinoxsync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * Share log: shows the cleaned log first, then saves it to a chosen file,
 * sends it through the share sheet, or uploads it as a secret gist on the
 * user's GitHub account.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareLogDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf("preview") } // preview, saving, saved, code, uploading, done, error
    var code by remember { mutableStateOf<GistShare.DeviceCode?>(null) }
    var link by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { text = AppLog.report(context) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        step = "saving"
        scope.launch {
            val report = text ?: AppLog.report(context)
            if (AppLog.saveTo(context, uri, report)) {
                AppLog.i("ZevoSync", "log saved")
                step = "saved"
            } else {
                error = "Could not save the log."
                step = "error"
            }
        }
    }

    fun copy(label: String, value: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
    }

    fun upload() = scope.launch {
        try {
            if (!GistShare.signedIn(context)) {
                val c = GistShare.start()
                code = c
                step = "code"
                GistShare.finish(context, c)
            }
            step = "uploading"
            link = GistShare.upload(context, text.orEmpty())
            AppLog.i("ZevoSync", "log uploaded as a secret gist")
            step = "done"
        } catch (e: GistShare.Failure) {
            error = e.message.orEmpty(); step = "error"
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(when (step) { "code" -> "Sign in to GitHub"; "done" -> "Log uploaded"; else -> "Share log" }) },
        text = {
            Column {
                when (step) {
                    "preview" -> {
                        Text("This is everything that will be shared. Private details are removed.", fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        val t = text
                        if (t == null) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else SelectionContainer {
                            Text(
                                t, fontFamily = FontFamily.Monospace, fontSize = 10.5.sp,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).verticalScroll(rememberScrollState()).padding(8.dp),
                            )
                        }
                        if (GistShare.configured) {
                            Spacer(Modifier.height(8.dp))
                            Text("Upload makes a secret gist on the signed-in GitHub account. Anyone with the link can read it.", fontSize = 12.sp, color = Avx.c.ink2)
                        }
                    }
                    "saving" -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Saving…", fontSize = 13.sp)
                    }
                    "saved" -> Text("Log saved.", fontSize = 13.sp)
                    "code" -> {
                        val c = code
                        Text("On GitHub, enter this code and allow access to gists:", fontSize = 13.sp)
                        Spacer(Modifier.height(10.dp))
                        Text(c?.userCode.orEmpty(), fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.size(8.dp))
                            Text("Waiting for GitHub…", fontSize = 13.sp, color = Avx.c.ink2)
                        }
                    }
                    "uploading" -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(8.dp))
                        Text("Uploading…", fontSize = 13.sp)
                    }
                    "done" -> {
                        Text("Anyone with this link can read the log:", fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        SelectionContainer { Text(link, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                    }
                    "error" -> Text(error, fontSize = 13.sp, color = Avx.c.warn)
                }
            }
        },
        confirmButton = {
            when (step) {
                "preview" -> FlowRow(horizontalArrangement = Arrangement.End) {
                    TextButton(enabled = text != null, onClick = { saveLauncher.launch(AppLog.fileName()) }) { Text("Save") }
                    TextButton(enabled = text != null, onClick = { AppLog.share(context, text.orEmpty()); onClose() }) { Text("Send as file") }
                    if (GistShare.configured) TextButton(enabled = text != null, onClick = { upload() }) { Text("Upload") }
                }
                "code" -> TextButton(onClick = {
                    code?.let {
                        copy("GitHub code", it.userCode)
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.verifyUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) { Text("Copy code and open GitHub") }
                "done" -> Row {
                    TextButton(onClick = { copy("Log link", link) }) { Text("Copy link") }
                    TextButton(onClick = {
                        context.startActivity(Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link), "Share the link",
                        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text("Share link") }
                }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(if (step == "done" || step == "saved") "Done" else "Cancel") } },
    )
}
