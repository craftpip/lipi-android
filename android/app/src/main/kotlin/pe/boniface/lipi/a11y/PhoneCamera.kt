package pe.boniface.lipi.a11y

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import android.util.Range
import pe.boniface.lipi.R

/**
 * The back camera as a gyroscope, for the camera mouse: what it sees is looked at in memory, frame by frame
 * ([CameraTurn]), and never kept or sent. [turned] gets the phone's turning in radians a second around its own axes,
 * as a gyroscope gives it, and the seconds it covers; [sees] whether the picture can be followed. Both on the main
 * thread, as [start] and [stop].
 */
class PhoneCamera(
    private val context: Context,
    private val turned: (x: Float, y: Float, z: Float, seconds: Float) -> Unit,
    private val sees: (Boolean) -> Unit,
) {
    private val main = Handler(context.mainLooper)
    private var run: Run? = null

    fun start() {
        if (run != null) return
        if (!allowed(context)) return sees(false)
        run = Run().also { CameraService.start(context, it::open) { main.post { if (run === it) sees(false) } } }
    }

    fun stop() {
        val run = run ?: return
        this.run = null
        run.close()
        CameraService.stop(context)
    }

    /** One opening of the camera; everything but its making runs on its own thread. */
    private inner class Run {
        private val thread = HandlerThread("camera mouse").apply { start() }
        private val handler = Handler(thread.looper)
        private var closed = false
        private var device: CameraDevice? = null
        private var reader: ImageReader? = null
        private val turn = CameraTurn()
        private var lastAt = 0L
        private var blind = 0 // frames in a row that told nothing
        private var seeing: Boolean? = null
        private var degrees = 90
        private var perPixel = 0f // radians

        fun close() {
            handler.post {
                closed = true
                runCatching { device?.close() }
                runCatching { reader?.close() }
                thread.quitSafely()
            }
        }

        fun open() {
            handler.post {
                if (!closed) try {
                    openNow()
                } catch (e: Exception) { // taken away, in use, or switched off by the owner
                    lost(e)
                }
            }
        }

        private fun lost(why: Any) {
            Log.w("Lipi", "camera mouse: $why")
            say(false)
        }

        private fun say(can: Boolean) {
            if (seeing == can) return
            seeing = can
            main.post { if (run === this) sees(can) }
        }

        @SuppressLint("MissingPermission") // start asked
        private fun openNow() {
            val cameras = context.getSystemService(CameraManager::class.java)
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
            } ?: return lost("no back camera")
            val about = cameras.getCameraCharacteristics(id)
            degrees = about.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            val wide = about.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width ?: 5f
            val focal = about.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4f
            perPixel = wide / focal / CameraTurn.WIDTH
            val size = about.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!.getOutputSizes(ImageFormat.YUV_420_888)
                .filter { it.width * 3 == it.height * 4 && it.width >= 2 * CameraTurn.WIDTH }.minByOrNull { it.width }
                ?: return lost("no small picture")
            val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 3)
            this.reader = reader
            reader.setOnImageAvailableListener({ if (!closed) it.acquireLatestImage()?.use(::look) }, handler)
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    if (closed) return camera.close()
                    try {
                        watch(camera, about, reader)
                    } catch (e: Exception) {
                        lost(e)
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                    if (!closed) lost("taken by another app")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (!closed) lost("error $error")
                }
            }, handler)
        }

        private fun watch(camera: CameraDevice, about: CameraCharacteristics, reader: ImageReader) {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(reader.surface)
                // The steadiest and fastest it does up to 30 a second; longer exposures would smear a turn.
                about.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper <= 30 }
                    ?.maxWithOrNull(compareBy<Range<Int>> { it.upper }.thenBy { it.lower })
                    ?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
                // Fixed focus: hunting for it would make the picture breathe.
                val modes = about.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
                if (CameraMetadata.CONTROL_AF_MODE_OFF in modes) {
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, 1f) // a metre
                }
                set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }.build()
            val session = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed) return
                    try {
                        session.setRepeatingRequest(request, null, handler)
                    } catch (e: Exception) {
                        lost(e)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) = lost("not configured")
            }
            camera.createCaptureSession(
                SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(reader.surface)), { handler.post(it) }, session),
            )
        }

        private fun look(image: Image) {
            val at = image.timestamp
            val seconds = if (lastAt == 0L) 0f else (at - lastAt) / 1e9f
            lastAt = at
            if (seconds > GAP) turn.reset()
            val step = turn.next(brightness(image))
            if (step == null) {
                if (++blind == BLIND) say(false)
                return
            }
            blind = 0
            say(true)
            if (seconds <= 0f || seconds > GAP) return
            // The sensor sits sideways in the phone; as the owner sees it, the picture went right and down by:
            val (right, down) = when (degrees) {
                90 -> -step.y to step.x
                180 -> -step.x to -step.y
                270 -> step.y to -step.x
                else -> step.x to step.y
            }
            // It goes right when the phone turns left, down when its top tips back, and clockwise when it rolls the
            // other way: each is more around its axis.
            val x = down * perPixel / seconds
            val y = right * perPixel / seconds
            val z = step.roll / seconds
            // In slices over the time to the next frame, so the pointer glides.
            for (slice in 0 until SLICES) main.postDelayed({ if (run === this) turned(x, y, z, seconds / SLICES) }, slice * SLICE_MS)
        }

        /** The picture's brightness, shrunk to [CameraTurn]'s frame. */
        private fun brightness(image: Image): IntArray {
            val plane = image.planes[0]
            val bytes = plane.buffer
            val each = image.width / CameraTurn.WIDTH
            val out = IntArray(CameraTurn.WIDTH * CameraTurn.HEIGHT)
            for (y in 0 until CameraTurn.HEIGHT) for (x in 0 until CameraTurn.WIDTH) {
                // Two by two of the pixels it stands for, times four: finer than a mean.
                val i = y * each * plane.rowStride + x * each * plane.pixelStride
                val next = i + each / 2 * plane.pixelStride
                val under = each / 2 * plane.rowStride
                val sum = (bytes[i].toInt() and 255) + (bytes[next].toInt() and 255) +
                    (bytes[i + under].toInt() and 255) + (bytes[next + under].toInt() and 255)
                out[y * CameraTurn.WIDTH + x] = sum / 4
            }
            return out
        }
    }

    companion object {
        private const val GAP = 0.2f // seconds
        private const val BLIND = 15 // frames: half a second
        private const val SLICES = 4
        private const val SLICE_MS = 8L

        fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }
}

/** The camera's foreground service: Android gives an app that isn't on screen no camera without one. Main thread. */
class CameraService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        pending = (pending - 1).coerceAtLeast(0)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.camera_mouse_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.brand_mark).setContentTitle(getString(R.string.camera_mouse_title)).build()
        val started = try {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            true
        } catch (e: Exception) {
            Log.w("Lipi", "camera foreground refused", e)
            false
        }
        if (pending > 0) return START_NOT_STICKY // a newer start decides
        val ready = onReady
        val refused = onRefused
        onReady = null
        onRefused = null
        when {
            ready == null -> stopSelf() // stopped before it began
            started -> ready()
            else -> {
                refused?.invoke()
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): IBinder? = null

    companion object {
        private const val CHANNEL = "camera_mouse"
        private const val ID = 100 // RecordingService has 1, DownloadWorker those from 2
        private var pending = 0 // starts Android hasn't delivered: a stop before then would crash the app
        private var onReady: (() -> Unit)? = null
        private var onRefused: (() -> Unit)? = null

        fun start(context: Context, ready: () -> Unit, refused: () -> Unit) {
            onReady = ready
            onRefused = refused
            try {
                context.startForegroundService(Intent(context, CameraService::class.java))
                pending++
            } catch (e: Exception) {
                Log.w("Lipi", "camera service refused", e)
                onReady = null
                onRefused = null
                refused()
            }
        }

        fun stop(context: Context) {
            onReady = null
            onRefused = null
            if (pending == 0) context.stopService(Intent(context, CameraService::class.java))
        }
    }
}
