package com.genui.learn.feature.chat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.abs
import kotlin.math.max

/**
 * ChatGPT-style inline bottom-sheet camera:
 * - Top ~38% shows the dimmed chat screen (tap to dismiss).
 * - Bottom ~62% is a rounded-top pure-black live Camera2 viewfinder with
 *   bottom-left Back, bottom-center large white Shutter, and bottom-right More (flash / flip).
 */
@Composable
fun InlineCameraSheet(
    visible: Boolean,
    onCaptured: (Bitmap) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(enabled = visible) { onDismiss() }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(160)),
        modifier = Modifier.fillMaxSize(),
    ) {
        val context = LocalContext.current
        var useFrontCamera by remember { mutableStateOf(false) }
        var flashEnabled by remember { mutableStateOf(false) }
        var isCapturing by remember { mutableStateOf(false) }
        var showMoreMenu by remember { mutableStateOf(false) }
        var cameraController by remember { mutableStateOf<InlineCamera2Controller?>(null) }

        val shutterScale by animateFloatAsState(
            targetValue = if (isCapturing) 0.88f else 1f,
            animationSpec = tween(100),
            label = "shutter_scale",
        )

        DisposableEffect(Unit) {
            onDispose {
                cameraController?.release()
                cameraController = null
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // Dimmed top chat backdrop — tap to dismiss
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )

            // Bottom rounded-top black camera viewfinder sheet (uses animateEnterExit so slide plays cleanly)
            run {
                val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(0.62f)
                        .animateEnterExit(
                            enter = slideInVertically(tween(240)) { it / 2 },
                            exit = slideOutVertically(tween(200)) { it / 2 },
                        )
                        .clip(sheetShape)
                        .background(Color.Black)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) {
                    // Live Camera2 TextureView preview
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).also { tv ->
                                val ctrl = InlineCamera2Controller(
                                    context = ctx,
                                    textureView = tv,
                                    onError = { msg ->
                                        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                    },
                                )
                                cameraController = ctrl
                                ctrl.start(useFront = useFrontCamera, flashOn = flashEnabled)
                            }
                        },
                        update = { _ ->
                            cameraController?.updateConfig(useFront = useFrontCamera, flashOn = flashEnabled)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Subtle bottom dark scrim so controls always pop cleanly over bright paper
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(148.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                                ),
                            ),
                    )

                    // Bottom controls: [ ← ]   [ Shutter ]   [ ⋮ ]
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 28.dp, vertical = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "关闭拍照",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        // Large solid white circular shutter button
                        Box(
                            modifier = Modifier
                                .size(74.dp)
                                .scale(shutterScale)
                                .clip(CircleShape)
                                .background(Color.White)
                                .clickable(enabled = !isCapturing) {
                                    val ctrl = cameraController ?: return@clickable
                                    isCapturing = true
                                    ctrl.takePhoto { bmp ->
                                        isCapturing = false
                                        if (bmp != null) {
                                            onCaptured(bmp)
                                            onDismiss()
                                        } else {
                                            Toast.makeText(context, "拍照失败，请重试", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                        )

                        Box {
                            IconButton(
                                onClick = { showMoreMenu = true },
                                modifier = Modifier.size(48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "相机选项",
                                    tint = Color.White,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = showMoreMenu,
                                onDismissRequest = { showMoreMenu = false },
                                containerColor = Color(0xFF232325),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Cameraswitch,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = if (useFrontCamera) "切换后置镜头" else "切换前置镜头",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                        )
                                    },
                                    onClick = {
                                        showMoreMenu = false
                                        useFrontCamera = !useFrontCamera
                                        if (useFrontCamera) flashEnabled = false
                                    },
                                )
                                if (!useFrontCamera) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (flashEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = if (flashEnabled) "关闭闪光灯" else "开启闪光灯",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = Color.White,
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            flashEnabled = !flashEnabled
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private class InlineCamera2Controller(
    private val context: Context,
    private val textureView: TextureView,
    private val onError: (String) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val mainHandler = Handler(context.mainLooper)
    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var previewSize: Size = Size(1280, 960)
    private var sensorOrientation: Int = 90
    private var currentUseFront: Boolean = false
    private var currentFlashOn: Boolean = false
    private var released = false

    fun start(useFront: Boolean, flashOn: Boolean) {
        currentUseFront = useFront
        currentFlashOn = flashOn
        startBackgroundThread()
        if (textureView.isAvailable) {
            openCamera(textureView.width, textureView.height)
        } else {
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                    openCamera(width, height)
                }

                override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                    configureTransform(width, height)
                }

                override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
            }
        }
    }

    fun updateConfig(useFront: Boolean, flashOn: Boolean) {
        if (released) return
        if (useFront != currentUseFront) {
            currentUseFront = useFront
            currentFlashOn = flashOn
            closeCameraOnly()
            if (textureView.isAvailable) {
                openCamera(textureView.width, textureView.height)
            }
        } else if (flashOn != currentFlashOn) {
            currentFlashOn = flashOn
            updatePreviewRepeating()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openCamera(viewWidth: Int, viewHeight: Int) {
        if (released) return
        val handler = bgHandler ?: return
        val targetFacing = if (currentUseFront) {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        val cameraId = runCatching {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == targetFacing
            } ?: cameraManager.cameraIdList.firstOrNull()
        }.getOrNull() ?: run {
            mainHandler.post { onError("未检测到可用相机") }
            return
        }

        val chars = runCatching { cameraManager.getCameraCharacteristics(cameraId) }.getOrNull() ?: return
        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return

        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java)?.toList().orEmpty()
        previewSize = chooseBestSize(previewSizes, maxDim = 1440)
        val jpegSizes = map.getOutputSizes(ImageFormat.JPEG)?.toList().orEmpty()
        val captureSize = chooseBestSize(jpegSizes, maxDim = 2048)

        imageReader?.close()
        imageReader = ImageReader.newInstance(captureSize.width, captureSize.height, ImageFormat.JPEG, 2)

        mainHandler.post { configureTransform(viewWidth, viewHeight) }

        runCatching {
            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (released) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createPreviewSession(camera)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cameraDevice === camera) cameraDevice = null
                        mainHandler.post { onError("无法打开相机 ($error)") }
                    }
                },
                handler,
            )
        }.onFailure {
            mainHandler.post { onError("打开相机失败") }
        }
    }

    @Suppress("DEPRECATION")
    private fun createPreviewSession(camera: CameraDevice) {
        val st = textureView.surfaceTexture ?: return
        val reader = imageReader ?: return
        val handler = bgHandler ?: return
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        val previewSurface = Surface(st)
        runCatching {
            camera.createCaptureSession(
                listOf(previewSurface, reader.surface),
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (released || cameraDevice == null) {
                            session.close()
                            return
                        }
                        captureSession = session
                        updatePreviewRepeating()
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        mainHandler.post { onError("相机预览配置失败") }
                    }
                },
                handler,
            )
        }
    }

    private fun updatePreviewRepeating() {
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val st = textureView.surfaceTexture ?: return
        val handler = bgHandler ?: return
        val previewSurface = Surface(st)
        runCatching {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(previewSurface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(
                    CaptureRequest.FLASH_MODE,
                    if (currentFlashOn && !currentUseFront) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF,
                )
            }
            session.setRepeatingRequest(builder.build(), null, handler)
        }
    }

    fun takePhoto(onResult: (Bitmap?) -> Unit) {
        val camera = cameraDevice
        val session = captureSession
        val reader = imageReader
        val handler = bgHandler
        if (released || camera == null || session == null || reader == null || handler == null) {
            mainHandler.post { onResult(null) }
            return
        }

        reader.setOnImageAvailableListener({ r ->
            val image = runCatching { r.acquireLatestImage() }.getOrNull()
            if (image == null) {
                mainHandler.post { onResult(null) }
                return@setOnImageAvailableListener
            }
            val bitmap = try {
                val buf = image.planes[0].buffer
                val bytes = ByteArray(buf.remaining())
                buf.get(bytes)
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                raw?.let { rotateBitmap(it, computeJpegRotation(), mirror = currentUseFront) }
            } catch (_: Throwable) {
                null
            } finally {
                image.close()
            }
            mainHandler.post { onResult(bitmap) }
        }, handler)

        runCatching {
            val captureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(reader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(
                    CaptureRequest.FLASH_MODE,
                    if (currentFlashOn && !currentUseFront) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF,
                )
            }
            session.capture(
                captureBuilder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult,
                    ) = Unit
                },
                handler,
            )
        }.onFailure {
            mainHandler.post { onResult(null) }
        }
    }

    private fun computeJpegRotation(): Int {
        val displayRot = runCatching { textureView.display?.rotation ?: Surface.ROTATION_0 }.getOrDefault(Surface.ROTATION_0)
        val deviceDegrees = when (displayRot) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (currentUseFront) {
            (sensorOrientation + deviceDegrees) % 360
        } else {
            (sensorOrientation - deviceDegrees + 360) % 360
        }
    }

    private fun rotateBitmap(src: Bitmap, degrees: Int, mirror: Boolean): Bitmap {
        if (degrees == 0 && !mirror) return src
        val matrix = Matrix().apply {
            if (degrees != 0) postRotate(degrees.toFloat())
            if (mirror) postScale(-1f, 1f)
        }
        val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
        if (rotated !== src && !src.isRecycled) src.recycle()
        return rotated
    }

    private fun configureTransform(viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val matrix = Matrix()
        val viewRect = RectF(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        // Sensor previewSize is landscape; in portrait, display buffer width/height are swapped
        val swapped = sensorOrientation == 90 || sensorOrientation == 270
        val bufW = if (swapped) previewSize.height.toFloat() else previewSize.width.toFloat()
        val bufH = if (swapped) previewSize.width.toFloat() else previewSize.height.toFloat()

        val scale = max(viewWidth / bufW, viewHeight / bufH)
        val scaledW = bufW * scale
        val scaledH = bufH * scale
        val sx = scaledW / viewWidth
        val sy = scaledH / viewHeight
        matrix.setScale(sx, sy, viewRect.centerX(), viewRect.centerY())
        textureView.setTransform(matrix)
    }

    private fun chooseBestSize(sizes: List<Size>, maxDim: Int): Size {
        if (sizes.isEmpty()) return Size(1280, 960)
        val candidates = sizes.filter { max(it.width, it.height) <= maxDim }
        val pool = if (candidates.isNotEmpty()) candidates else sizes
        return pool.maxByOrNull { size ->
            val area = size.width.toLong() * size.height.toLong()
            val ratio = size.width.toFloat() / size.height.toFloat().coerceAtLeast(1f)
            val ratioPenalty = (abs(ratio - 4f / 3f) * 500_000f).toLong()
            area - ratioPenalty
        } ?: sizes.first()
    }

    private fun startBackgroundThread() {
        if (bgThread != null) return
        val thread = HandlerThread("LuminaCamera2").apply { start() }
        bgThread = thread
        bgHandler = Handler(thread.looper)
    }

    private fun closeCameraOnly() {
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    fun release() {
        released = true
        closeCameraOnly()
        bgThread?.quitSafely()
        bgThread = null
        bgHandler = null
    }
}
