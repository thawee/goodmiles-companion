package io.github.thawee.goodmiles.companion

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface as ComposeSurface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Lightweight built-in Camera2 + ZXing QR code scanner dialog for instant 1-tap pairing
 * with Goodmiles Cabin's Phone Remote QR code (zero CameraX/MLKit dependencies).
 */
@Composable
fun QrScannerDialog(
    onScanned: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var cameraError by remember { mutableStateOf<String?>(null) }
    var delivered by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ComposeSurface(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Scan Cabin Remote QR", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Point your camera at the QR code shown in Goodmiles Cabin → Camp → Phone Remote.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (cameraError != null) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF0B1220))
                                .padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(cameraError.orEmpty(), color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                    }
                } else {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black),
                    ) {
                        CameraQrPreview(
                            context = context,
                            onQrText = { text ->
                                if (!delivered) {
                                    delivered = true
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onScanned(text)
                                }
                            },
                            onError = { cameraError = it },
                        )
                        // Scan reticle overlay
                        Canvas(Modifier.fillMaxSize()) {
                            val pad = size.minDimension * 0.18f
                            val arm = size.minDimension * 0.14f
                            val stroke = 5f
                            val c = Color(0xFF38BDF8)
                            val l = pad
                            val r = size.width - pad
                            val t = pad
                            val b = size.height - pad
                            drawLine(c, Offset(l, t), Offset(l + arm, t), stroke)
                            drawLine(c, Offset(l, t), Offset(l, t + arm), stroke)
                            drawLine(c, Offset(r, t), Offset(r - arm, t), stroke)
                            drawLine(c, Offset(r, t), Offset(r, t + arm), stroke)
                            drawLine(c, Offset(l, b), Offset(l + arm, b), stroke)
                            drawLine(c, Offset(l, b), Offset(l, b - arm), stroke)
                            drawLine(c, Offset(r, b), Offset(r - arm, b), stroke)
                            drawLine(c, Offset(r, b), Offset(r, b - arm), stroke)
                        }
                    }
                }

                Spacer(Modifier.height(2.dp))
                OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun CameraQrPreview(
    context: Context,
    onQrText: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val controller = remember(context) { Camera2QrController(context, onQrText, onError) }
    DisposableEffect(controller) {
        onDispose { controller.close() }
    }
    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = controller.surfaceListener
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

private class Camera2QrController(
    private val context: Context,
    private val onQrText: (String) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("QrScanner").apply { start() }
    private val bgHandler = Handler(thread.looper)
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var lastDecodeMs = 0L
    @Volatile
    private var closed = false

    val surfaceListener =
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                openCamera(surface)
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = Unit

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                close()
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
        }

    @SuppressLint("MissingPermission")
    private fun openCamera(previewTexture: SurfaceTexture) {
        val manager = context.getSystemService(CameraManager::class.java)
        if (manager == null) {
            postError("Camera unavailable on this device.")
            return
        }
        val cameraId =
            runCatching {
                manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                        CameraCharacteristics.LENS_FACING_BACK
                } ?: manager.cameraIdList.firstOrNull()
            }.getOrNull()
        if (cameraId == null) {
            postError("No camera found on this device.")
            return
        }
        try {
            manager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (closed) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        startPreview(camera, previewTexture)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        postError("Could not open camera (code $error).")
                    }
                },
                bgHandler,
            )
        } catch (e: SecurityException) {
            postError("Camera permission required to scan QR codes.")
        } catch (e: Exception) {
            postError("Camera error: ${e.message ?: "unavailable"}")
        }
    }

    @Suppress("DEPRECATION")
    private fun startPreview(camera: CameraDevice, previewTexture: SurfaceTexture) {
        val width = 640
        val height = 480
        previewTexture.setDefaultBufferSize(width, height)
        val previewSurface = Surface(previewTexture)
        val imgReader =
            ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ r ->
                    val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                    try {
                        val now = System.currentTimeMillis()
                        if (closed || now - lastDecodeMs < 180L) return@setOnImageAvailableListener
                        lastDecodeMs = now
                        val yPlane = img.planes[0]
                        val buf = yPlane.buffer
                        val rowStride = yPlane.rowStride
                        val w = img.width
                        val h = img.height
                        val data = ByteArray(buf.remaining())
                        buf.get(data)
                        val source =
                            PlanarYUVLuminanceSource(
                                data,
                                rowStride,
                                h,
                                0,
                                0,
                                w.coerceAtMost(rowStride),
                                h,
                                false,
                            )
                        val bitmap = BinaryBitmap(HybridBinarizer(source))
                        val result = runCatching { reader.decode(bitmap, hints) }.getOrNull()
                        reader.reset()
                        val text = result?.text?.trim()
                        if (!text.isNullOrEmpty() && !closed) {
                            mainHandler.post { onQrText(text) }
                        }
                    } finally {
                        img.close()
                    }
                }, bgHandler)
            }
        imageReader = imgReader

        try {
            val request =
                camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(previewSurface)
                    addTarget(imgReader.surface)
                }
            camera.createCaptureSession(
                listOf(previewSurface, imgReader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (closed) {
                            session.close()
                            return
                        }
                        captureSession = session
                        runCatching { session.setRepeatingRequest(request.build(), null, bgHandler) }
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        postError("Could not start camera preview.")
                    }
                },
                bgHandler,
            )
        } catch (e: Exception) {
            postError("Preview failed: ${e.message ?: "unknown"}")
        }
    }

    private fun postError(msg: String) {
        if (!closed) mainHandler.post { onError(msg) }
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching { captureSession?.close() }
        runCatching { cameraDevice?.close() }
        runCatching { imageReader?.close() }
        captureSession = null
        cameraDevice = null
        imageReader = null
        thread.quitSafely()
    }
}
