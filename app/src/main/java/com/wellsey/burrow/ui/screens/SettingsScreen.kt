package com.wellsey.burrow.ui.screens

import com.wellsey.burrow.ui.components.SectionHeader
import com.wellsey.burrow.ui.components.BoldTopBar
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wellsey.burrow.Opening

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var opening by remember { mutableStateOf(Opening.isOn(context)) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0.dp),
        topBar = {
            BoldTopBar(title = "Settings", onBack = onBack)
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader("Appearance")
            com.wellsey.burrow.SeasonalSetting(androidx.compose.ui.Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            ListItem(
                headlineContent = { Text("Opening animation") },
                supportingContent = { Text("Plays when you open Burrow") },
                trailingContent = { Switch(checked = opening, onCheckedChange = null) },
                modifier = Modifier.toggleable(opening, role = Role.Switch) {
                    opening = it
                    Opening.setOn(context, it)
                },
            )
            SectionHeader("About")
            ListItem(
                headlineContent = { Text("Version $version") },
                supportingContent = { Text("See what's new on GitHub") },
                modifier = Modifier.clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/wellsey001/Burrow/releases/latest")))
                    }
                },
            )
        }
    }
}
