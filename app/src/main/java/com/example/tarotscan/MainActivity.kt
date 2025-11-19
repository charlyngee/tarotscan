package com.example.tarotscan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as ComposeSize
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.tarotscan.ui.theme.TarotScanTheme
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OpenCVLoader.initDebug()
        setContent {
            TarotScanTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    TarotScanApp()
                }
            }
        }
    }
}

@Composable
fun TarotScanApp() {
    var imageToReview by remember { mutableStateOf<Pair<Bitmap, Rect>?>(null) }
    val context = LocalContext.current

    if (imageToReview == null) {
        MainScreen(onImageSelected = { uri ->
            val inputStream = context.contentResolver.openInputStream(uri)
            val originalBitmap = BitmapFactory.decodeStream(inputStream)

            // For testing: use a fixed rectangle instead of auto-detection.
            // val autoCropRect = findBestCropRect(originalBitmap) ?: Rect(0, 0, originalBitmap.width, originalBitmap.height)
            val insetX = originalBitmap.width / 10
            val insetY = originalBitmap.height / 10
            val autoCropRect = Rect(insetX, insetY, originalBitmap.width - insetX, originalBitmap.height - insetY)

            imageToReview = Pair(originalBitmap, autoCropRect)
        })
    } else {
        val (bitmap, rect) = imageToReview!!
        ReviewScreen(
            originalBitmap = bitmap,
            initialCropRect = rect,
            onAccept = { croppedBitmap ->
                saveImage(croppedBitmap, context)
                imageToReview = null
            },
            onReject = {
                imageToReview = null
            }
        )
    }
}

@Composable
fun MainScreen(onImageSelected: (Uri) -> Unit) {
    val context = LocalContext.current
    val cardsDir = File(context.filesDir, "cards")
    if (!cardsDir.exists()) {
        cardsDir.mkdirs()
    }
    var imageFiles by remember { mutableStateOf(cardsDir.listFiles()?.toList() ?: emptyList()) }

    // Refresh grid when returning to the screen
    DisposableEffect(Unit) {
        imageFiles = cardsDir.listFiles()?.toList() ?: emptyList()
        onDispose { }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let { onImageSelected(it) } }
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(
            onClick = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            modifier = Modifier.padding(16.dp)
        ) {
            Text("Import card photo")
        }

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 128.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(8.dp)
        ) {
            items(imageFiles) { file ->
                AsyncImage(
                    model = file,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.aspectRatio(0.6f).padding(4.dp)
                )
            }
        }
    }
}

@Composable
fun ReviewScreen(originalBitmap: Bitmap, initialCropRect: Rect, onAccept: (Bitmap) -> Unit, onReject: () -> Unit) {
    var cropRect by remember { mutableStateOf(initialCropRect) }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
             DraggableCropArea(originalBitmap = originalBitmap, cropRect = cropRect) { newRect ->
                cropRect = newRect
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Button(onClick = {
                // Create the final cropped bitmap using the state updated by DraggableCropArea.
                val croppedBitmap = Bitmap.createBitmap(
                    originalBitmap,
                    cropRect.left,
                    cropRect.top,
                    cropRect.width(),
                    cropRect.height()
                )
                onAccept(croppedBitmap)
            }) {
                Text("Accept")
            }
            Button(onClick = onReject) {
                Text("Reject")
            }
        }
    }
}

/*
@SuppressLint("UnusedBoxWithConstraintsScope")
@Composable
fun OLDDraggableCropArea(originalBitmap: Bitmap, cropRect: Rect, onRectChanged: (Rect) -> Unit) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        // Convert the Android Bitmap into a Compose ImageBitmap for drawing.
        val imageBitmap = originalBitmap.asImageBitmap()

        // --- Aspect Ratio and Scaling Calculations ---

        // Get the aspect ratio of the source image (width / height).
        val imageAspectRatio = imageBitmap.width.toFloat() / imageBitmap.height.toFloat()
        // Get the aspect ratio of the available display area (the Box).
        val boxAspectRatio = constraints.maxWidth.toFloat() / constraints.maxHeight.toFloat()

        // Determine the final display size of the image to preserve its aspect ratio (letterboxing).
        val displayImageSize = if (imageAspectRatio > boxAspectRatio) {
            // If the image is WIDER than the box, match the box's width and scale the height.
            ComposeSize(
                width = constraints.maxWidth.toFloat(),
                height = constraints.maxWidth.toFloat() / imageAspectRatio
            )
        } else {
            // If the image is TALLER than the box, match the box's height and scale the width.
            ComposeSize(
                width = constraints.maxHeight.toFloat() * imageAspectRatio,
                height = constraints.maxHeight.toFloat()
            )
        }

        // Calculate the offsets to center the letterboxed image within the Box.
        val offsetX = (constraints.maxWidth - displayImageSize.width) / 2
        val offsetY = (constraints.maxHeight - displayImageSize.height) / 2

        // --- Coordinate Conversion Helpers ---

        // Scaling factors to convert between bitmap and screen coordinates.
        val scaleX = displayImageSize.width / imageBitmap.width
        val scaleY = displayImageSize.height / imageBitmap.height

        // Converts a Rect from the original bitmap's coordinate system to the screen's coordinate system.
        fun bitmapToScreen(rect: Rect): Rect {
            return Rect(
                (rect.left * scaleX + offsetX).toInt(),
                (rect.top * scaleY + offsetY).toInt(),
                (rect.right * scaleX + offsetX).toInt(),
                (rect.bottom * scaleY + offsetY).toInt()
            )
        }

        // Converts a Rect from the screen's coordinate system back to the bitmap's coordinate system.
        fun screenToBitmap(rect: Rect): Rect {
            return Rect(
                ((rect.left - offsetX) / scaleX).toInt(),
                ((rect.top - offsetY) / scaleY).toInt(),
                ((rect.right - offsetX) / scaleX).toInt(),
                ((rect.bottom - offsetY) / scaleY).toInt()
            ).also {
                // Ensure the resulting rectangle is within the bounds of the original bitmap.
                it.left = max(0, it.left)
                it.top = max(0, it.top)
                it.right = min(originalBitmap.width, it.right)
                it.bottom = min(originalBitmap.height, it.bottom)
            }
        }

        // --- State Management for Screen Coordinates ---

        // Convert the initial cropRect from bitmap to screen coordinates.
        val screenCropRect = bitmapToScreen(cropRect)
        // Hold the top-left and bottom-right corners of the screen rectangle in state.
        var topLeft by remember { mutableStateOf(Offset(screenCropRect.left.toFloat(), screenCropRect.top.toFloat())) }
        var bottomRight by remember { mutableStateOf(Offset(screenCropRect.right.toFloat(), screenCropRect.bottom.toFloat())) }

        // This effect runs when the initial `cropRect` changes to update the on-screen rectangle.
        LaunchedEffect(cropRect) {
            val newScreenRect = bitmapToScreen(cropRect)
            topLeft = Offset(newScreenRect.left.toFloat(), newScreenRect.top.toFloat())
            bottomRight = Offset(newScreenRect.right.toFloat(), newScreenRect.bottom.toFloat())
        }

        // --- Drawing ---
        Canvas(modifier = Modifier.matchParentSize()) {
            // 1. Draw the letterboxed image.
            drawImage(
                image = imageBitmap,
                // The top-left corner where the image drawing should start.
                dstOffset = IntOffset(offsetX.roundToInt(), offsetY.roundToInt()),
                // The size the image will be drawn on the canvas, preserving its aspect ratio.
                dstSize = IntSize(displayImageSize.width.roundToInt(), displayImageSize.height.roundToInt())
            )

            // --- Draw the Overlay and Crop Rectangle (using clipping) ---

            // 2. Define the path for the cropping rectangle.
            val cropPath = Path().apply {
                addRect(androidx.compose.ui.geometry.Rect(topLeft, bottomRight))
            }

            // 3. Clip the drawing area. The `Difference` operation creates a cutout,
            // so that subsequent drawing commands only affect the area OUTSIDE the path.
            clipPath(path = cropPath, clipOp = ClipOp.Difference) {
                // 4. Draw the semi-transparent scrim. Because of the clipping,
                // this will only be drawn outside the cropPath, creating the overlay effect.
                drawRect(Color.Black.copy(alpha = 0.5f))
            }

            // 5. Draw a white border around the crop area, outside the clipping region.
            drawRect(
                color = Color.White,
                topLeft = topLeft,
                size = ComposeSize(bottomRight.x - topLeft.x, bottomRight.y - topLeft.y),
                style = Stroke(2.dp.toPx())
            )
        }
    }
}
*/

@Composable
fun DraggableCropArea(originalBitmap: Bitmap, cropRect: Rect, onRectChanged: (Rect) -> Unit) {
    var scale by remember { mutableStateOf(1f) }
    var offsetX by remember { mutableStateOf(0f) }
    var offsetY by remember { mutableStateOf(0f) }

    val density = LocalDensity.current

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val boxWidth = this.constraints.maxWidth.toFloat()
        val boxHeight = constraints.maxHeight.toFloat()

        Image(
            bitmap = originalBitmap.asImageBitmap(),
            contentDescription = "Image to crop",
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offsetX += pan.x
                        offsetY += pan.y
                    }
                }
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offsetX,
                    translationY = offsetY
                ),
            contentScale = ContentScale.Fit
        )

        val padding = with(density) { 32.dp.toPx() }
        val availableWidth = boxWidth - (padding * 2)
        val availableHeight = boxHeight - (padding * 2)

        val targetAspectRatio = 2.75f / 4.75f
        val availableAspectRatio = availableWidth / availableHeight

        val cropWidth: Float
        val cropHeight: Float
        if (availableAspectRatio > targetAspectRatio) {
            cropHeight = availableHeight
            cropWidth = cropHeight * targetAspectRatio
        } else {
            cropWidth = availableWidth
            cropHeight = cropWidth / targetAspectRatio
        }

        val cropLeft = (boxWidth - cropWidth) / 2
        val cropTop = (boxHeight - cropHeight) / 2

        // --- Calculate and Report the True Crop Rectangle (NEW) ---
        LaunchedEffect(scale, offsetX, offsetY) {
            val bmpWidth = originalBitmap.width.toFloat()
            val bmpHeight = originalBitmap.height.toFloat()

            // Calculate the size of the letterboxed image inside the BoxWithConstraints.
            val imageAspectRatio = bmpWidth / bmpHeight
            val boxAspectRatio = boxWidth / boxHeight
            val fitSize = if (imageAspectRatio > boxAspectRatio) {
                ComposeSize(boxWidth, boxWidth / imageAspectRatio)
            } else {
                ComposeSize(boxHeight * imageAspectRatio, boxHeight)
            }
            val fitOffsetX = (boxWidth - fitSize.width) / 2
            val fitOffsetY = (boxHeight - fitSize.height) / 2

            // --- Inverse Transformation ---
            // This maps a point from the screen back to the original bitmap's coordinates.
            // It works by reversing the transformations in the opposite order they were applied.
            fun screenToBitmap(screenPoint: Offset): Offset {
                // 1. Un-pan: Reverse the panning offset.
                val pannedX = screenPoint.x - offsetX
                val pannedY = screenPoint.y - offsetY

                // 2. Un-scale: Reverse the zoom, scaling from the center of the view.
                val centerX = boxWidth / 2
                val centerY = boxHeight / 2
                val unscaledX = ((pannedX - centerX) / scale) + centerX
                val unscaledY = ((pannedY - centerY) / scale) + centerY

                // 3. Un-letterbox: Convert from the letterboxed coordinate space to the final bitmap space.
                val bmpX = ((unscaledX - fitOffsetX) / fitSize.width) * bmpWidth
                val bmpY = ((unscaledY - fitOffsetY) / fitSize.height) * bmpHeight
                return Offset(bmpX, bmpY)
            }

            // Map the top-left and bottom-right corners of the screen crop zone to bitmap coordinates.
            val bitmapTopLeft = screenToBitmap(Offset(cropLeft, cropTop))
            val bitmapBottomRight = screenToBitmap(Offset(cropLeft + cropWidth, cropTop + cropHeight))

            // Create the final Rect and notify the parent.
            val finalCropRect = Rect(
                bitmapTopLeft.x.roundToInt(),
                bitmapTopLeft.y.roundToInt(),
                bitmapBottomRight.x.roundToInt(),
                bitmapBottomRight.y.roundToInt()
            )
            onRectChanged(finalCropRect)
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            val cropPath = Path().apply {
                addRect(androidx.compose.ui.geometry.Rect(cropLeft, cropTop, cropLeft + cropWidth, cropTop + cropHeight))
            }

            clipPath(path = cropPath, clipOp = ClipOp.Difference) {
                drawRect(Color.Black.copy(alpha = 0.5f))
            }

            drawRect(
                color = Color.White,
                topLeft = Offset(cropLeft, cropTop),
                size = ComposeSize(cropWidth, cropHeight),
                style = Stroke(2.dp.toPx())
            )
        }
    }
}

fun findBestCropRect(bitmap: Bitmap): Rect? {
    val mat = Mat()
    val gray = Mat()
    val blurred = Mat()
    val thresh = Mat()
    val hierarchy = Mat()
    val contours = ArrayList<org.opencv.core.MatOfPoint>()

    try {
        Utils.bitmapToMat(bitmap, mat)
        Imgproc.cvtColor(mat, gray, Imgproc.COLOR_BGR2GRAY)
        Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
        Imgproc.threshold(blurred, thresh, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        Imgproc.findContours(thresh, contours, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)

        val targetAspectRatio = 4.75 / 2.75
        val aspectRatioTolerance = 0.3 // Increased tolerance slightly
        val minContourArea = mat.size().area() * 0.1

        var bestMatch: org.opencv.core.MatOfPoint? = null
        var smallestDiff = Double.MAX_VALUE

        for (contour in contours) {
            val rect = Imgproc.boundingRect(contour)
            if (rect.area() < minContourArea) continue

            val aspectRatio = if (rect.height > 0) rect.width.toDouble() / rect.height.toDouble() else 0.0
            val diff = abs(aspectRatio - targetAspectRatio)

            if (diff < smallestDiff) {
                smallestDiff = diff
                bestMatch = contour
            }
        }

        if (bestMatch != null && smallestDiff < aspectRatioTolerance) {
            val ocrRect = Imgproc.boundingRect(bestMatch)
            if (ocrRect.area() / mat.size().area() < 0.95) {
                return Rect(ocrRect.x, ocrRect.y, ocrRect.x + ocrRect.width, ocrRect.y + ocrRect.height)
            }
        }

    } finally {
        mat.release()
        gray.release()
        blurred.release()
        thresh.release()
        hierarchy.release()
        contours.forEach { it.release() }
    }
    return null
}

fun saveImage(bitmap: Bitmap, context: Context) {
    val cardsDir = File(context.filesDir, "cards")
    if (!cardsDir.exists()) {
        cardsDir.mkdirs()
    }
    val file = File(cardsDir, "${UUID.randomUUID()}.jpg")
    file.outputStream().use {
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
    }
}
