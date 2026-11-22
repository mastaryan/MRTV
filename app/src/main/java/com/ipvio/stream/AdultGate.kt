package com.ipvio.stream

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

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
}

@Composable
fun AdultEnableGate(onEnabled: () -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(if (Parental.pinSet) 1 else 2) }
    var first by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    when (step) {
        1 -> PinPad(
            "PIN eingeben", "Inhalte für Erwachsene sind mit einer PIN geschützt.", err,
            { pin ->
                if (Parental.unlockSession(ctx, pin)) { AdultGate.enable(ctx); err = null; onEnabled() }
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
                if (pin == first) { Parental.setPin(ctx, pin); AdultGate.enable(ctx); err = null; onEnabled() }
                else { err = "Die PINs stimmen nicht überein"; step = 2 }
            },
            { step = 2 }
        )
    }
}
