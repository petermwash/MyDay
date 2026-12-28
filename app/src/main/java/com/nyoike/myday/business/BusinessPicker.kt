package com.nyoike.myday.business

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nyoike.myday.business.model.Business
import com.nyoike.myday.day.AnimatedEditor
import com.nyoike.myday.day.stage

/**
 * The name, zone and currency form one switch button with a full-width touch target.
 * The staged sheet lists only profiles. Selecting a different profile disposes the
 * old ledger composition, including its scroll positions and transient confirmations.
 * @param state Current directory and activity lock from the Business controller.
 * @param business Active profile from the same read as the visible journal.
 * @param actions Requests for selection, renaming and additional setup.
 * @param gradient Original dial palette, animated alongside the shared theme.
 */
@Composable
internal fun BusinessPicker(state: BusinessState, business: Business, actions: BusinessActions, gradient: Brush) {
    val colors = MaterialTheme.colorScheme
    var picker by remember { mutableStateOf<Business?>(null) }
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("switch-business")
        .clickable(enabled = !state.busy, role = Role.Button, onClickLabel = "Switch or add business") { picker = business }
        .padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(business.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium.copy(brush = gradient),
                fontWeight = FontWeight.Black)
            Text("Switch ▾", color = colors.primary, style = MaterialTheme.typography.labelLarge)
        }
        Text("${business.currency} · ${business.zone}", color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium)
    }
    AnimatedEditor(picker, { picker = null }, { false }, {}) { profile, stages, modifier ->
        var name by remember(profile.id) { mutableStateOf<String?>(null) }
        Surface(modifier, shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState()).animateContentSize().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Businesses", Modifier.stage(stages[0]).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                Column(Modifier.selectableGroup().stage(stages[1])) {
                    state.profiles.forEach { item ->
                        val active = profile.id == item.id
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp)
                            .selectable(active, enabled = !state.busy, role = Role.RadioButton, onClick = {
                                picker = null
                                if (!active) actions.select(item.id)
                            }), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = active, onClick = null)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(item.name, fontWeight = FontWeight.Bold)
                                Text("${item.currency} · ${item.zone}", color = colors.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (name == null) {
                    TextButton(onClick = { name = profile.name }, modifier = Modifier.stage(stages[2])) {
                        Text("Rename current business")
                    }
                } else {
                    OutlinedTextField(name.orEmpty(), { if (it.length <= 60) name = it },
                        label = { Text("Business name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                FlowRow(Modifier.stage(stages[3]), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { picker = null }) { Text("Cancel") }
                    if (name == null) Button(onClick = {
                        picker = null
                        actions.adding(true)
                    }) { Text("Add business") }
                    else Button(enabled = !name.isNullOrBlank(), onClick = {
                        actions.rename(name.orEmpty())
                        picker = null
                    }) { Text("Save name") }
                }
            }
        }
    }
}
