package app.vorota

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import app.vorota.ui.GatesScreen
import app.vorota.ui.LinkScreen
import app.vorota.ui.Palette
import app.vorota.ui.SettingsPanel

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (debuggable && intent.getBooleanExtra("demo", false)) vm.enableDemo()
        setContent {
            var settings by rememberSaveable { mutableStateOf(false) }
            BackHandler(enabled = settings) { settings = false }

            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Palette.bgTop, Palette.bgBottom)))
            ) {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Crossfade(targetState = vm.account != null, label = "screen") { linked ->
                        if (linked) GatesScreen(vm, onSettings = { settings = true })
                        else LinkScreen(vm)
                    }
                }
                AnimatedVisibility(
                    visible = settings && vm.account != null,
                    enter = fadeIn() + slideInHorizontally { it / 3 },
                    exit = fadeOut() + slideOutHorizontally { it / 3 },
                ) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                        SettingsPanel(vm, onClose = { settings = false })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.syncFloating()
        if (vm.account != null) vm.refresh(silent = true)
    }
}
