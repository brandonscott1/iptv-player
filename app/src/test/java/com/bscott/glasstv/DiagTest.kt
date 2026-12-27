package com.bscott.glasstv

import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.window.Dialog
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class DiagTest {
    @get:Rule val compose = createComposeRule()
    @Before fun quick() { PreviewMode.enabled = true; androidx.test.espresso.IdlingPolicies.setMasterPolicyTimeout(15, java.util.concurrent.TimeUnit.SECONDS) }

    private fun plain() = compose.setContent {
        var t by remember { mutableStateOf("") }
        val fr = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { fr.requestFocus() } }
        Dialog(onDismissRequest = {}) { OutlinedTextField(t, { t = it }, singleLine = true, modifier = Modifier.focusRequester(fr)) }
    }
    @Test fun a_plainTextBoxInDialog() { plain(); compose.waitForIdle() }
    @Test fun b_plainManualClock() {
        compose.mainClock.autoAdvance = false
        plain(); compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.DirectionDown) }
        compose.mainClock.advanceTimeBy(1_000)
    }
    @Test fun c_haloDialogManualClock() {
        compose.mainClock.autoAdvance = false
        var open by mutableStateOf(true)
        compose.setContent { if (open) com.bscott.glasstv.ui.TextInputDialog("Search", "", onDone = {}, onCancel = { open = false }) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.onAllNodes(isRoot()).onLast().performKeyInput { pressKey(Key.Back) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        org.junit.Assert.assertFalse(open)
    }
}
