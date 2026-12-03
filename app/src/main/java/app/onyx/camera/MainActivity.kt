package app.onyx.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.onyx.camera.data.AppSettings
import app.onyx.camera.editor.EditorScreen
import app.onyx.camera.editor.EditorViewModel
import app.onyx.camera.ui.CameraScreen
import app.onyx.camera.ui.CameraViewModel
import app.onyx.camera.ui.Screen
import app.onyx.camera.ui.LaunchSequence
import app.onyx.camera.ui.ModeBuilder
import app.onyx.camera.ui.fx.Living
import app.onyx.camera.ui.fx.LivingBackground
import app.onyx.camera.ui.fx.LocalTilt
import app.onyx.camera.ui.fx.Tilt
import app.onyx.camera.ui.fx.TiltSensor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.saveable.rememberSaveable
import app.onyx.camera.ui.SettingsScreen
import app.onyx.camera.ui.components.Pill
import app.onyx.camera.ui.theme.LocalOnyx
import app.onyx.camera.ui.theme.Motion
import app.onyx.camera.ui.theme.OnyxTheme

class MainActivity : ComponentActivity() {

    private val vm: CameraViewModel by viewModels()
    private val editor: EditorViewModel by viewModels()

    // Controls drift a few pixels with the phone's tilt.
    private val tilt = Tilt()
    private val tiltSensor by lazy { TiltSensor(this, tilt) }
    private lateinit var orientation: OrientationEventListener

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        orientation = object : OrientationEventListener(this) {
            override fun onOrientationChanged(deg: Int) {
                if (deg != ORIENTATION_UNKNOWN) vm.deviceOrientation = deg
            }
        }

        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val s = settings ?: AppSettings()
            OnyxTheme(s.theme, s.accent) {
              CompositionLocalProvider(LocalTilt provides tilt) {
                var granted by remember {
                    mutableStateOf(ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
                }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
                val ask = { if (!granted) launcher.launch(Manifest.permission.CAMERA) }
                // The microphone is asked for the first time a video mode opens; video still records without it.
                val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.micGranted = it }
                val ui0 by vm.ui.collectAsStateWithLifecycle()
                var micAsked by rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(ui0.mode.isVideo, granted) {
                    vm.micGranted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (ui0.mode.isVideo && granted && !vm.micGranted && !micAsked) {
                        micAsked = true
                        micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
                // The launch sequence plays once, on first launch; decided when settings load.
                var intro by rememberSaveable { mutableStateOf<Boolean?>(null) }
                LaunchedEffect(settings != null) {
                    if (settings != null && intro == null) {
                        intro = !s.onboarded
                        if (!s.onboarded) return@LaunchedEffect
                        ask()
                    }
                }

                Box(Modifier.fillMaxSize().background(LocalOnyx.current.bg)) {
                    if (granted && settings != null) App(s, controlsIn = intro == false, onReplayIntro = { vm.show(Screen.CAMERA); intro = true })
                    when (intro) {
                        true -> LaunchSequence(
                            cameraReady = granted,
                            onChosen = { vm.setPhone(it, finishOnboarding = false) },
                            onAskPermission = ask,
                            onSkip = {
                                vm.setPhone(vm.profileOf(s), finishOnboarding = true)
                                intro = false
                            },
                            onFinished = { p ->
                                vm.setPhone(p, finishOnboarding = true)
                                intro = false
                                vm.toast("Tuned for ${p.spoken}")
                            },
                        )
                        false -> if (!granted) PermissionScreen(ask)
                        null -> {}
                    }
                }
              }
            }
        }
    }

    @Composable
    private fun App(s: AppSettings, controlsIn: Boolean, onReplayIntro: () -> Unit) {
        val ui by vm.ui.collectAsStateWithLifecycle()
        val readout by vm.readout.collectAsStateWithLifecycle()
        val editorState by editor.state.collectAsStateWithLifecycle()
        val inSettings = ui.screen == Screen.SETTINGS
        val inEditor = ui.screen == Screen.EDITOR
        val inBuilder = ui.screen == Screen.MODE_BUILDER
        // The camera stays under the other screens, pushed back slightly for depth.
        val depth by animateFloatAsState(if (inSettings || inEditor || inBuilder) 0.94f else 1f, Motion.gentle(), label = "depth")

        Box(Modifier.fillMaxSize().background(LocalOnyx.current.bg)) {
            Box(Modifier.graphicsLayer { scaleX = depth; scaleY = depth; alpha = 0.4f + 0.6f * ((depth - 0.94f) / 0.06f) }) {
                CameraScreen(vm, s, ui, readout, controlsIn = controlsIn, onOpenPhoto = ::openLastPhoto)
            }
            AnimatedVisibility(
                visible = inSettings,
                enter = slideInHorizontally(Motion.sheet) { it } + fadeIn(Motion.fade()),
                exit = slideOutHorizontally(Motion.sheet) { it } + fadeOut(Motion.fade()),
            ) {
                Living(Modifier.fillMaxSize()) { SettingsScreen(vm, s, ui, onReplayIntro) }
            }
            // The editor grows out of the thumbnail in the bottom-left corner.
            AnimatedVisibility(
                visible = inEditor,
                enter = scaleIn(Motion.bouncy(), initialScale = 0.15f, transformOrigin = TransformOrigin(0.12f, 0.93f)) + fadeIn(Motion.fade(160)),
                exit = scaleOut(Motion.snappy(), targetScale = 0.15f, transformOrigin = TransformOrigin(0.12f, 0.93f)) + fadeOut(Motion.fade(200)),
            ) {
                // Barely-there life in the editor: colour judgement needs a calm, near-neutral surround.
                Living(Modifier.fillMaxSize(), strength = 0.06f) { EditorScreen(editor, editorState, onClose = { vm.show(Screen.CAMERA) }) }
            }
            // The mode builder rises from the mode carousel.
            AnimatedVisibility(
                visible = inBuilder && ui.editingMode != null,
                enter = slideInVertically(Motion.sheet) { it } + fadeIn(Motion.fade()),
                exit = slideOutVertically(Motion.sheet) { it } + fadeOut(Motion.fade()),
            ) {
                val draft = ui.editingMode
                if (draft != null) {
                    Living(Modifier.fillMaxSize()) { ModeBuilder(vm, draft, ui.backLenses, existing = s.customModes.any { it.id == draft.id }) }
                }
            }
        }
    }

    private fun openLastPhoto() {
        val uri = vm.ui.value.lastUri
        // Clips open in the system player; the editor is for photos.
        if (uri != null && contentResolver.getType(uri)?.startsWith("video") == true) {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // No photo yet: the editor opens on "Choose a photo".
            if (uri != null) editor.open(uri)
            vm.show(Screen.EDITOR)
            return
        }
        if (uri == null) { vm.toast("No photos yet"); return }
        // Older Android can't run the GPU editor; fall back to the system viewer.
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, contentResolver.getType(uri) ?: "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }
    }

    override fun onResume() {
        super.onResume()
        tiltSensor.start()
        orientation.enable()
        vm.onResume()
    }

    override fun onPause() {
        tiltSensor.stop()
        vm.onPause()
        orientation.disable()
        super.onPause()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val volume = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        val camKey = keyCode == KeyEvent.KEYCODE_CAMERA
        if ((volume && vm.settings.value?.volumeShutter == true || camKey) && vm.ui.value.screen == Screen.CAMERA) {
            if (event.repeatCount == 0) vm.shutter()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
}

@Composable
private fun PermissionScreen(onAsk: () -> Unit) {
    val c = LocalOnyx.current
    LivingBackground(Modifier.fillMaxSize())
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Onyx needs the camera", color = c.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Photos stay on your phone. Nothing is uploaded and no location is recorded.",
            color = c.textFaint, fontSize = 14.sp, textAlign = TextAlign.Center,
        )
        Pill("Allow camera", filled = true, onClick = onAsk)
    }
}
