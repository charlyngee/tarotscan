package com.example.tarotscan

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.core.net.toUri
import coil.compose.AsyncImage
import com.example.tarotscan.ui.theme.TarotScanTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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

// --- Data Models (NEW) ---

/**
 * Represents a single instance of a card placed on the layout canvas.
 * @param id A unique identifier for this specific instance.
 * @param frontUri The URI for the saved front image of the card.
 * @param backUri The URI for the saved back image of the card.
 * @param position The current center position of the card on the canvas.
 * @param rotation The current rotation of the card in degrees.
 * @param isFaceUp Whether the card is face-up or face-down.
 */
data class CardInstance(
    val id: Long,
    val frontUri: Uri,
    val backUri: Uri,
    val position: Offset = Offset.Zero,
    val rotation: Float = 0f,
    val isFaceUp: Boolean = false
)

// --- Navigation (NEW) ---

/**
 * A sealed class to represent the different screens in the app for navigation.
 */
sealed class Screen {
    object Main : Screen()
    object Layout : Screen()
}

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
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Main) }
    var imageToReview by remember { mutableStateOf<Pair<Bitmap, Boolean>?>(null) }
    val context = LocalContext.current

    if (imageToReview != null) {
        val (bitmap, isCardBack) = imageToReview!!
        val insetX = bitmap.width / 10
        val insetY = bitmap.height / 10
        val autoCropRect = Rect(insetX, insetY, bitmap.width - insetX, bitmap.height - insetY)

        ReviewScreen(
            originalBitmap = bitmap,
            initialCropRect = autoCropRect,
            onAccept = { croppedBitmap ->
                val fileName = if (isCardBack) "card_back.jpg" else null
                saveImage(croppedBitmap, context, fileName)
                imageToReview = null
            },
            onReject = { imageToReview = null }
        )
    } else {
        when (currentScreen) {
            is Screen.Main -> {
                MainScreen(
                    onImageSelected = { uri, isCardBack ->
                        val inputStream = context.contentResolver.openInputStream(uri)
                        val originalBitmap = BitmapFactory.decodeStream(inputStream)
                        imageToReview = Pair(originalBitmap, isCardBack)
                    },
                    onNavigateToLayout = { currentScreen = Screen.Layout }
                )
            }
            is Screen.Layout -> {
                LayoutScreen(onNavigateBack = { currentScreen = Screen.Main })
            }
        }
    }
}

@Composable
fun MainScreen(onImageSelected: (Uri, Boolean) -> Unit, onNavigateToLayout: () -> Unit) {
    val context = LocalContext.current
    // FIX: Read from the public Downloads/TarotScan directory to match the saveImage function.
    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val tarotScanDir = File(downloadsDir, "TarotScan")
    if (!tarotScanDir.exists()) {
        tarotScanDir.mkdirs()
    }
    var imageFiles by remember { mutableStateOf(tarotScanDir.listFiles()?.toList() ?: emptyList()) }

    // Refresh grid when returning to the screen
    DisposableEffect(Unit) {
        imageFiles = tarotScanDir.listFiles()?.filter { it.isFile && it.name != "card_back.jpg" } ?: emptyList()
        onDispose { }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let { onImageSelected(it, false) } }
    )
    val cardBackPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let { onImageSelected(it, true) } }
    )

    Column(
        modifier = Modifier.fillMaxSize().padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onNavigateToLayout) { Text("Go to Layout") }
            Button(onClick = { cardBackPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Text("Upload Card Back")
            }
        }

        Button(
            onClick = { photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            modifier = Modifier.padding(16.dp)
        ) {
            Text("Import Card Front")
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

/**
 * The screen for creating a card reading layout.
 */
@Composable
fun LayoutScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current

    // --- Deck Management State ---
    // A list of URIs for the shuffled card front images.
    var shuffledDeck by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // The URI for the single card back image.
    var cardBackUri by remember { mutableStateOf<Uri?>(null) }
    // The index of the next card to be drawn from the shuffledDeck.
    var drawIndex by remember { mutableStateOf(0) }

    // --- UI State ---
    // The list of CardInstance objects currently placed on the canvas.
    val cardsOnCanvas = remember { mutableStateListOf<CardInstance>() }
    // The "Draw Card" button is only enabled if there are cards left in the deck.
    val canDrawCard = drawIndex < shuffledDeck.size

    // --- Initialization Logic ---
    // This LaunchedEffect runs once when the LayoutScreen is first composed.
    // It's responsible for loading and shuffling the deck.
    LaunchedEffect(Unit) {
        // Find the public directory where cards are stored.
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val tarotScanDir = File(downloadsDir, "TarotScan")

        if (tarotScanDir.exists() && tarotScanDir.isDirectory) {
            // Find all saved files.
            val allFiles = tarotScanDir.listFiles() ?: emptyArray()

            // Find the single card back file.
            cardBackUri = allFiles.find { it.name == "card_back.jpg" }?.toUri()

            // Create the deck by finding all files that are NOT the card back,
            // converting them to URIs, and then shuffling them.
            shuffledDeck = allFiles
                .filter { it.isFile && it.name != "card_back.jpg" }
                .map { it.toUri() }
                .shuffled()
        }
        // Reset the draw index every time the screen is entered.
        drawIndex = 0
    }

    Column(modifier = Modifier.fillMaxSize().padding(top = 48.dp)) {
        // --- Top Bar ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onNavigateBack) {
                Text("Back to Main")
            }
            Button(
                onClick = {
                    // "Draw Card" logic.
                    if (canDrawCard && cardBackUri != null) {
                        // Get the URI for the next card front from the shuffled deck.
                        val frontUri = shuffledDeck[drawIndex]

                        // Create a new CardInstance.
                        val newCard = CardInstance(
                            id = System.currentTimeMillis(), // Simple unique ID
                            frontUri = frontUri,
                            backUri = cardBackUri!!,
                            // TODO: In the next step, we will place this in the center of the screen.
                            position = Offset.Zero,
                            isFaceUp = false
                        )

                        // Add the new card to the canvas and advance the draw index.
                        cardsOnCanvas.add(newCard)
                        drawIndex++
                    }
                },
                enabled = canDrawCard
            ) {
                Text("Draw Card")
            }
        }

        // --- Canvas Area ---
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
        ) {
            // Loop through the cards that have been drawn and display them.
            cardsOnCanvas.forEachIndexed { index, card ->
                DraggableRotatableCard(
                    card = card,
                    onDrag = { dragAmount ->
                        // FIX: Look up the most recent state of the card from the list
                        // to prevent using a "stale" position from the start of the drag gesture.
                        val currentCard = cardsOnCanvas[index]
                        val updatedCard = currentCard.copy(position = currentCard.position + dragAmount)
                        cardsOnCanvas[index] = updatedCard
                    },
                    onRotate = { rotationChange ->
                        val currentCard = cardsOnCanvas[index]
                        val updatedCard = currentCard.copy(rotation = currentCard.rotation + rotationChange)
                        cardsOnCanvas[index] = updatedCard
                    },
                    onFlip = {
                        // FIX: Look up the most recent state of the card from the list
                        // to prevent using a "stale" position from the start of the flip gesture.
                        val currentCard = cardsOnCanvas[index]
                        val updatedCard = currentCard.copy(isFaceUp = !currentCard.isFaceUp)
                        cardsOnCanvas[index] = updatedCard
                    }
                )
            }
        }
    }
}

/**
 * A composable that displays a single card, making it draggable, rotatable, and flippable.
 */
@Composable
fun DraggableRotatableCard(
    card: CardInstance,
    onDrag: (Offset) -> Unit,
    onRotate: (Float) -> Unit,
    onFlip: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(width = 100.dp, height = 100.dp * (4.75f / 2.75f))
            .offset { IntOffset(card.position.x.roundToInt(), card.position.y.roundToInt()) }
            .graphicsLayer {
                rotationZ = card.rotation
            }
            .pointerInput(Unit) {
                coroutineScope {
                    launch {
                        detectTransformGestures {
                            _, pan, _, rotationChange ->
                            onDrag(pan)
                            onRotate(rotationChange)
                        }
                    }
                    launch {
                        detectTapGestures(
                            onTap = { onFlip() }
                        )
                    }
                }
            }
    ) {
        // Use AsyncImage to load either the front or back image of the card.
        AsyncImage(
            model = if (card.isFaceUp) card.frontUri else card.backUri,
            contentDescription = "Tarot Card",
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
    }
}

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

/**
 * Saves the given bitmap to the public Downloads/TarotScan directory. (UPDATED for easy export)
 * This makes it easy to access and back up cropped images for testing.
 * @param bitmap The bitmap image to save.
 * @param context The Android context.
 * @param fileName An optional, specific filename to use (e.g., "card_back.jpg").
 */
fun saveImage(bitmap: Bitmap, context: Context, fileName: String? = null) {
    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val tarotScanDir = File(downloadsDir, "TarotScan")
    if (!tarotScanDir.exists()) {
        tarotScanDir.mkdirs()
    }

    val finalFileName = fileName ?: "${UUID.randomUUID()}.jpg"
    val file = File(tarotScanDir, finalFileName)

    file.outputStream().use {
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)
    }

    // FIX: Trigger the Media Scanner to make the file visible in other apps.
    MediaScannerConnection.scanFile(context, arrayOf(file.toString()), arrayOf("image/jpeg"), null)
}
