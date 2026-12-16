package com.forja.app.feature.focus

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forja.app.ForjaApp
import com.forja.app.core.designsystem.Accent2
import com.forja.app.core.designsystem.BodySmall
import com.forja.app.core.designsystem.BodyStrong
import com.forja.app.core.designsystem.BodyTiny
import com.forja.app.core.designsystem.EmberHot
import com.forja.app.core.designsystem.Positive
import com.forja.app.core.designsystem.Surface1
import com.forja.app.core.designsystem.Surface2
import com.forja.app.core.designsystem.TextDim
import com.forja.app.core.designsystem.TextPrimary
import com.forja.app.core.designsystem.TextSecondary
import com.forja.app.core.designsystem.components.ForjaCard
import com.forja.app.core.designsystem.components.ForjaSwitch
import com.forja.app.core.designsystem.components.LocalToast
import com.forja.app.core.designsystem.components.PrimaryButton
import com.forja.app.core.designsystem.components.SecondaryButton
import com.forja.app.core.designsystem.components.pressable
import com.forja.app.core.designsystem.monoLabel
import com.forja.app.core.focus.AllowedContact
import com.forja.app.core.focus.FocusContactFilter
import com.forja.app.core.focus.FocusContactShield
import com.forja.app.core.focus.FocusMonitorService
import com.forja.app.core.social.ContactEntry
import com.forja.app.core.social.ContactsReader
import com.forja.app.core.util.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ShieldCardFill = Color(0xE60E130B)
private val ShieldCardStroke = Color(0x2E90A873)
private val ShieldActiveStroke = Color(0x662FBE71)
private val PillShape = RoundedCornerShape(6.dp)

/**
 * Cardul „Liniște contacte” din Focus:
 * pune telefonul pe tăcut (Nu deranja) și lasă să sune tare DOAR contactele alese (apeluri, SMS, WhatsApp).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FocusContactShieldCard(
    app: ForjaApp,
    hasDnd: Boolean,
    hasNotifAccess: Boolean,
    focusOrDetoxRunning: Boolean,
    tick: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val toast = LocalToast.current

    val shieldOn by app.prefs.focusContactShieldOn.collectAsState(initial = false)
    val shieldUntil by app.prefs.focusShieldUntil.collectAsState(initial = 0L)
    val allowedJson by app.prefs.focusAllowedContacts.collectAsState(initial = "[]")
    val allowCalls by app.prefs.focusAllowCalls.collectAsState(initial = true)
    val allowMessages by app.prefs.focusAllowMessages.collectAsState(initial = true)
    val includeWhatsApp by app.prefs.focusIncludeWhatsApp.collectAsState(initial = true)
    val stats by FocusContactShield.stats.collectAsState()

    val allowed = remember(allowedJson) { FocusContactFilter.decodeAllowed(allowedJson) }
    val standaloneOn = shieldUntil > System.currentTimeMillis() + tick * 0L
    val shieldRunning = stats.active || standaloneOn || (focusOrDetoxRunning && shieldOn)

    var pickerOpen by remember { mutableStateOf(false) }
    var manualOpen by remember { mutableStateOf(false) }
    var contactsGranted by remember { mutableStateOf(ContactsReader.granted(context)) }

    val contactsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        contactsGranted = granted
        if (granted) pickerOpen = true
        else toast.show("Fără acces la agendă poți adăuga contacte manual.")
    }

    // Ține oglinda rapidă din SharedPreferences mereu sincronizată cu DataStore.
    LaunchedEffect(shieldOn, standaloneOn, allowedJson, allowCalls, allowMessages, includeWhatsApp) {
        FocusContactShield.syncConfig(
            ctx = context,
            enabled = shieldOn || standaloneOn,
            allowedJson = allowedJson,
            allowCalls = allowCalls,
            allowMessages = allowMessages,
            includeWhatsApp = includeWhatsApp
        )
        FocusContactShield.refreshStats(context)
    }

    fun persistAllowed(next: List<AllowedContact>) {
        val encoded = FocusContactFilter.encodeAllowed(next)
        scope.launch { app.prefs.setFocusAllowedContacts(encoded) }
    }

    fun addOrRemove(entry: AllowedContact) {
        val normName = FocusContactFilter.normalizeName(entry.name)
        val tail = FocusContactFilter.phoneTail(entry.number)
        val exists = allowed.any { cur ->
            (tail.isNotEmpty() && FocusContactFilter.phoneTail(cur.number) == tail) ||
                (normName.isNotEmpty() && FocusContactFilter.normalizeName(cur.name) == normName)
        }
        val next = if (exists) {
            allowed.filterNot { cur ->
                (tail.isNotEmpty() && FocusContactFilter.phoneTail(cur.number) == tail) ||
                    (normName.isNotEmpty() && FocusContactFilter.normalizeName(cur.name) == normName)
            }
        } else {
            allowed + entry
        }
        persistAllowed(next)
    }

    fun startStandalone(minutes: Int) {
        if (!hasDnd) {
            FocusContactShield.openDndSettings(context)
            toast.show("Permite accesul „Nu deranja” pentru FORJA.")
            return
        }
        if (!hasNotifAccess) {
            FocusContactShield.openNotifListenerSettings(context)
            toast.show("Activează „FORJA · Notificări” pentru apeluri și WhatsApp.")
            return
        }
        scope.launch {
            app.prefs.setFocusContactShieldOn(true)
            app.prefs.setFocusShieldUntil(System.currentTimeMillis() + minutes * 60_000L)
            FocusContactShield.syncConfig(context, true, allowedJson, allowCalls, allowMessages, includeWhatsApp)
            FocusContactShield.activate(context)
            FocusMonitorService.start(context)
            val who = if (allowed.isEmpty()) "nimeni" else "${allowed.size} ${if (allowed.size == 1) "contact" else "contacte"}"
            toast.show("Liniște pornită ${Fmt.durationHm(minutes)}. Sună tare doar: $who.")
        }
    }

    ForjaCard(
        modifier = modifier.fillMaxWidth(),
        fill = ShieldCardFill,
        stroke = if (shieldRunning) ShieldActiveStroke else ShieldCardStroke
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Apeluri și mesaje", style = BodyStrong.copy(fontSize = 15.sp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (shieldRunning) "ACTIV" else if (shieldOn) "ARMAT" else "OPRIT",
                        style = monoLabel(8, 0.14f).copy(
                            color = if (shieldRunning) Positive else if (shieldOn) Accent2 else TextDim
                        ),
                        modifier = Modifier
                            .clip(PillShape)
                            .background(
                                if (shieldRunning) Color(0x262FBE71) else Color(0x14FFFFFF)
                            )
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    "În Focus tace tot telefonul — sună tare doar contactele alese (apeluri, SMS, WhatsApp).",
                    style = BodyTiny.copy(color = TextSecondary, lineHeight = 15.sp)
                )
            }
            Spacer(Modifier.width(10.dp))
            ForjaSwitch(
                checked = shieldOn,
                onCheckedChange = { on ->
                    scope.launch {
                        app.prefs.setFocusContactShieldOn(on)
                        if (!on) {
                            app.prefs.setFocusShieldUntil(0L)
                            FocusContactShield.deactivate(context)
                            toast.show("Scutul de contacte a fost oprit.")
                        } else if (focusOrDetoxRunning && hasDnd) {
                            FocusContactShield.activate(context)
                            toast.show("Scut contacte activat pe sesiunea curentă.")
                        }
                    }
                }
            )
        }

        // Permisiuni necesare (afișate compact, doar dacă lipsesc)
        if (!hasDnd || !hasNotifAccess) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x1AE0762E))
                    .border(1.dp, Color(0x4DE0762E), RoundedCornerShape(8.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Pentru filtrarea apelurilor și mesajelor WhatsApp ai nevoie de:",
                    style = BodyTiny.copy(color = TextPrimary)
                )
                if (!hasDnd) {
                    SecondaryButton(
                        "1. Permite „Nu deranja”",
                        onClick = { FocusContactShield.openDndSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (!hasNotifAccess) {
                    SecondaryButton(
                        if (!hasDnd) "2. Permite accesul la notificări" else "Permite accesul la notificări",
                        onClick = { FocusContactShield.openNotifListenerSettings(context) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // Canale permise pentru contactele VIP
        Text("CE TRECE DE LA CONTACTELE ALESE", style = monoLabel(8, 0.12f).copy(color = TextDim))
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ChannelToggleChip(
                label = "Apeluri",
                selected = allowCalls,
                onClick = { scope.launch { app.prefs.setFocusAllowCalls(!allowCalls) } },
                modifier = Modifier.weight(1f)
            )
            ChannelToggleChip(
                label = "SMS",
                selected = allowMessages,
                onClick = { scope.launch { app.prefs.setFocusAllowMessages(!allowMessages) } },
                modifier = Modifier.weight(1f)
            )
            ChannelToggleChip(
                label = "WhatsApp",
                selected = includeWhatsApp,
                onClick = { scope.launch { app.prefs.setFocusIncludeWhatsApp(!includeWhatsApp) } },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(12.dp))

        // Lista contactelor permise (X, Y...)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "CONTACTE PERMISE (${allowed.size})",
                style = monoLabel(8, 0.12f).copy(color = TextDim)
            )
            if (allowed.isNotEmpty()) {
                Text(
                    "Testează sunetul",
                    style = monoLabel(8, 0.10f).copy(color = Accent2),
                    modifier = Modifier.pressable({
                        FocusContactShield.testVipSound(context)
                        toast.show("Sunet VIP redat prin canalul de alarmă.")
                    })
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        if (allowed.isEmpty()) {
            Text(
                "Niciun contact ales — în Focus tace tot telefonul. Adaugă persoanele care pot să te sune sau să-ți scrie pe WhatsApp.",
                style = BodyTiny.copy(color = TextDim, lineHeight = 15.sp)
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                allowed.forEach { contact ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(PillShape)
                            .background(Color(0x222FBE71))
                            .border(1.dp, Color(0x522FBE71), PillShape)
                            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                    ) {
                        Column {
                            Text(
                                contact.name,
                                style = BodyStrong.copy(fontSize = 13.sp, color = TextPrimary),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (contact.number.isNotBlank()) {
                                Text(
                                    contact.number,
                                    style = BodyTiny.copy(fontSize = 10.sp, color = TextSecondary),
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Elimină ${contact.name}",
                            tint = TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .pressable({ addOrRemove(contact) })
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SecondaryButton(
                "+ Din agendă",
                onClick = {
                    if (ContactsReader.granted(context)) {
                        contactsGranted = true
                        pickerOpen = true
                    } else {
                        contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS)
                    }
                },
                modifier = Modifier.weight(1.3f)
            )
            SecondaryButton(
                "+ Manual",
                onClick = { manualOpen = true },
                modifier = Modifier.weight(1f)
            )
        }

        // Stare live / Pornire rapidă independentă
        Spacer(Modifier.height(12.dp))
        if (stats.active && (stats.silencedCount > 0 || stats.allowedCount > 0)) {
            val who = stats.lastAllowedNames.takeIf { it.isNotEmpty() }?.joinToString(", ")
            Text(
                buildString {
                    append("Silențiate: ${stats.silencedCount} · Permise: ${stats.allowedCount}")
                    if (who != null) append(" ($who)")
                },
                style = monoLabel(8, 0.10f).copy(color = Positive)
            )
            Spacer(Modifier.height(8.dp))
        }

        if (standaloneOn) {
            val leftMin = ((shieldUntil - System.currentTimeMillis()) / 60_000L).toInt().coerceAtLeast(1)
            SecondaryButton(
                "Oprește liniștea (${Fmt.durationHm(leftMin)})",
                onClick = {
                    scope.launch {
                        app.prefs.setFocusShieldUntil(0L)
                        if (!focusOrDetoxRunning) FocusContactShield.deactivate(context)
                        toast.show("Liniștea a fost oprită. Sunetul a revenit la normal.")
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        } else if (focusOrDetoxRunning && shieldOn) {
            Text(
                "Activ automat cât durează sesiunea de Focus / Detox.",
                style = BodyTiny.copy(color = Positive)
            )
        } else {
            Text(
                "PORNEȘTE DOAR LINIȘTEA ACUM (SAU AUTOMAT ÎN FOCUS)",
                style = monoLabel(8, 0.10f).copy(color = TextDim)
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(30 to "30 min", 60 to "1 oră", 120 to "2 ore").forEach { (min, label) ->
                    SecondaryButton(
                        label,
                        onClick = { startStandalone(min) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (pickerOpen && contactsGranted) {
        ContactsPickerSheet(
            allowed = allowed,
            onToggle = { c -> addOrRemove(AllowedContact(c.name, c.number)) },
            onDismiss = { pickerOpen = false }
        )
    }

    if (manualOpen) {
        ManualContactSheet(
            onAdd = { name, number ->
                addOrRemove(AllowedContact(name.trim(), number.trim()))
                manualOpen = false
                toast.show("Contact adăugat: ${name.trim()}")
            },
            onDismiss = { manualOpen = false }
        )
    }
}

@Composable
private fun ChannelToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(PillShape)
            .background(if (selected) Color(0x286F855A) else Color(0x14FFFFFF))
            .border(1.dp, if (selected) Accent2 else Color(0x22FFFFFF), PillShape)
            .pressable(onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp)
    ) {
        Text(
            text = if (selected) "✓ $label" else label,
            style = monoLabel(9, 0.08f).copy(color = if (selected) TextPrimary else TextDim),
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactsPickerSheet(
    allowed: List<AllowedContact>,
    onToggle: (ContactEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var allContacts by remember { mutableStateOf<List<ContactEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        allContacts = withContext(Dispatchers.IO) { ContactsReader.read(context) }
        loading = false
    }

    val filtered = remember(allContacts, query) {
        val q = FocusContactFilter.normalizeName(query)
        val qDigits = query.filter { it.isDigit() }
        if (q.isBlank() && qDigits.isBlank()) allContacts.take(120)
        else allContacts.filter { c ->
            (q.isNotBlank() && FocusContactFilter.normalizeName(c.name).contains(q)) ||
                (qDigits.isNotBlank() && c.number.filter { it.isDigit() }.contains(qDigits))
        }.take(120)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Text("Alege contactele permise", style = BodyStrong.copy(fontSize = 18.sp))
            Spacer(Modifier.height(4.dp))
            Text(
                "Doar aceste persoane vor suna tare în Focus (apel, SMS și WhatsApp).",
                style = BodyTiny.copy(color = TextSecondary)
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Caută nume sau număr…", style = BodySmall.copy(color = TextDim)) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent2,
                    unfocusedBorderColor = Color(0x33FFFFFF),
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))

            if (loading) {
                Text("Se încarcă agenda…", style = BodySmall.copy(color = TextSecondary))
            } else if (filtered.isEmpty()) {
                Text("Niciun contact găsit.", style = BodySmall.copy(color = TextSecondary))
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.number + "|" + it.name }) { entry ->
                        val tail = FocusContactFilter.phoneTail(entry.number)
                        val normName = FocusContactFilter.normalizeName(entry.name)
                        val picked = allowed.any { a ->
                            (tail.isNotEmpty() && FocusContactFilter.phoneTail(a.number) == tail) ||
                                (normName.isNotEmpty() && FocusContactFilter.normalizeName(a.name) == normName)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (picked) Color(0x242FBE71) else Surface2)
                                .border(
                                    1.dp,
                                    if (picked) Color(0x662FBE71) else Color(0x14FFFFFF),
                                    RoundedCornerShape(8.dp)
                                )
                                .pressable({ onToggle(entry) })
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(if (picked) Positive else Color(0x286F855A))
                            ) {
                                if (picked) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                } else {
                                    Text(
                                        entry.name.take(1).uppercase(),
                                        style = BodyStrong.copy(fontSize = 13.sp, color = TextPrimary)
                                    )
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.name, style = BodyStrong.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(entry.number, style = BodyTiny.copy(color = TextSecondary), maxLines = 1)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Gata", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManualContactSheet(
    onAdd: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Text("Adaugă contact manual", style = BodyStrong.copy(fontSize = 18.sp))
            Spacer(Modifier.height(4.dp))
            Text(
                "Scrie exact numele cum apare în agendă sau pe WhatsApp și opțional numărul.",
                style = BodyTiny.copy(color = TextSecondary)
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text("Nume (ex. Mama, Alex)", style = BodyTiny) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent2,
                    unfocusedBorderColor = Color(0x33FFFFFF),
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = number,
                onValueChange = { number = it },
                singleLine = true,
                label = { Text("Număr telefon (opțional, ex. 0722...)", style = BodyTiny) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent2,
                    unfocusedBorderColor = Color(0x33FFFFFF),
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                "Salvează contactul",
                onClick = { if (name.isNotBlank() || number.isNotBlank()) onAdd(name.ifBlank { number }, number) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
