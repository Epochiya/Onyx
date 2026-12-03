package app.onyx.camera

import android.Manifest
import android.graphics.SurfaceTexture
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import app.onyx.camera.camera.CameraEngine
import app.onyx.camera.camera.ClipStore
import app.onyx.camera.camera.ManualControls
import app.onyx.camera.camera.PhoneProfile
import app.onyx.camera.data.PhotoFormat
import app.onyx.camera.data.Processing
import app.onyx.camera.data.VideoRes
import app.onyx.camera.data.VideoSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Records a short clip through the real camera pipeline on the emulator's virtual camera. */
@RunWith(AndroidJUnit4::class)
class RecordingTest {

    @get:Rule
    val perms: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.CAMERA)

    @Test
    fun recordsAPlayableClip() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = CameraEngine(ctx).apply { profile = PhoneProfile.OTHER }
        val lens = engine.lenses.firstOrNull { !it.front }
        assumeTrue("no back camera on this emulator", lens != null)
        val texture = SurfaceTexture(false) // detached: no screen needed
        val spec = VideoSpec(res = VideoRes.FHD, fps = 30, hevc = false)
        engine.start(lens!!, texture, PhotoFormat.JPEG, Processing(), ManualControls(), manual = false, video = spec)
        val clip = ClipStore.create(ctx, "TEST_CLIP_" + System.currentTimeMillis())
        engine.startRecording(clip.pfd.fileDescriptor, 0, audio = false)
        delay(2500)
        val ok = engine.stopRecording()
        ClipStore.finish(ctx, clip, keep = ok)
        engine.stop()
        assertTrue("recorder produced no clip", ok)
        val size = ctx.contentResolver.query(clip.uri, arrayOf(MediaStore.Video.Media.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) it.getLong(0) else 0L
        } ?: 0L
        ctx.contentResolver.delete(clip.uri, null, null)
        assertTrue("clip is empty ($size bytes)", size > 10_000)
        engine.release()
    }
}
