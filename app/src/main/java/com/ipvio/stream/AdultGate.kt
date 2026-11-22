package com.ipvio.stream

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Gate in front of the 18+ rail item and the Live TV Adults row when Hide adult is on.
 * A correct PIN (or a newly set PIN) turns adults on and then runs [pending].
 */
object AdultGate {
    var pending by mutableStateOf<(() -> Unit)?>(null)
        private set

    fun request(then: () -> Unit) {
        if (!AdultsLogic.needsUnlock(Parental.hideAdult)) then()
        else pending = then
    }

    fun clear() { pending = null }

    fun enable(ctx: Context) {
        Parental.setHide(ctx, false)
    }

    const val WARN_TITLE = "Inhalte für Erwachsene sind jetzt freigeschaltet."
    const val WARN_BODY = "Um sie wieder zu sperren, gehe zu Einstellungen und schalte „Inhalte für Erwachsene ausblenden“ ein."
}

/** After a successful 18+ / Adults unlock: one OK button, TV-focusable and usable on a phone. */
@Composable
fun AdultUnlockWarn(onOk: () -> Unit) {
    val fr = remember { FocusRequester() }
    BackHandler { onOk() }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(150); runCatching { fr.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(Color(0xB8000000)).testTag("adult-unlock-warn"),
        contentAlignment = Alignment.Center
    ) {
        val shape = RoundedCornerShape(20.dp)
        Column(
            Modifier
                .padding(16.dp)
                .widthIn(max = 640.dp)
                .clip(shape)
                .background(Surf)
                .border(1.dp, DS.Overlay3, shape)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(AdultGate.WARN_TITLE, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(AdultGate.WARN_BODY, color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center)
            PillButton("OK", Modifier.focusRequester(fr).testTag("adult-unlock-warn-ok"), light = true) { onOk() }
        }
    }
}

@Composable
fun AdultEnableGate(onEnabled: () -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(if (Parental.pinSet) 1 else 2) }
    var first by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    if (warn) {
        AdultUnlockWarn(onEnabled)
        return
    }
    when (step) {
        1 -> PinPad(
            "PIN eingeben", "Inhalte für Erwachsene sind mit einer PIN geschützt.", err,
            { pin ->
                if (Parental.unlockSession(ctx, pin)) { AdultGate.enable(ctx); err = null; warn = true }
                else err = Parental.pinError()
            },
            onCancel
        )
        2 -> PinPad(
            "Neue PIN festlegen", "Wähle eine 4-stellige PIN.", err,
            { first = it; err = null; step = 3 },
            onCancel
        )
        else -> PinPad(
            "PIN bestätigen", "Gib die PIN noch einmal ein.", err,
            { pin ->
                if (pin == first) { Parental.setPin(ctx, pin); AdultGate.enable(ctx); err = null; warn = true }
                else { err = "Die PINs stimmen nicht überein"; step = 2 }
            },
            { step = 2 }
        )
    }
}
