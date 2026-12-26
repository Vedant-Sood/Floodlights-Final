package org.floodlight.replay.capture

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Handler
import android.util.Size
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor

/** Takes one sharp picture into memory, also while the live camera runs. Main thread only. */
class StillCamera(private val activity: ComponentActivity, private val worker: Executor, private val handler: Handler) {
    private var token = 0
    private var provider: ProcessCameraProvider? = null
    private var bound: ImageCapture? = null
    val busy: Boolean get() = bound != null

    /** Calls back once with an upright picture, or null. */
    fun take(done: (Bitmap?) -> Unit) {
        cancel()
        val mine = token
        fun finish(picture: Bitmap?) { handler.post { if (mine == token) { cancel(); done(picture) } } }
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (mine != token) return@addListener
            try {
                val size = ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
                val use = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setFlashMode(ImageCapture.FLASH_MODE_AUTO).setResolutionSelector(size).build()
                provider = future.get(); bound = use
                provider!!.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, use)
                // Let exposure and focus settle first. In the dark the flash adds several seconds.
                handler.postDelayed({
                    if (mine == token) use.takePicture(worker, object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: ImageProxy) = finish(try { image.use(::upright) } catch (_: RuntimeException) { null } catch (_: OutOfMemoryError) { null })
                        override fun onError(failure: ImageCaptureException) = finish(null)
                    })
                }, 700)
                handler.postDelayed({ finish(null) }, 15_000)
            } catch (_: Exception) { finish(null) }
        }, ContextCompat.getMainExecutor(activity))
    }

    fun cancel() {
        token++
        bound?.let { try { provider?.unbind(it) } catch (_: RuntimeException) { } }
        bound = null
    }

    private fun upright(image: ImageProxy): Bitmap? {
        val buffer = image.planes[0].buffer; val jpeg = ByteArray(buffer.remaining()); buffer.get(jpeg)
        val picture = ExternalCamera.decode(jpeg, 2600) ?: return null
        val turn = image.imageInfo.rotationDegrees
        if (turn == 0) return picture
        return Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
    }
}
