package com.example.automation

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.nio.FloatBuffer
import java.util.zip.ZipInputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

data class DetectionBox(
    val rect: RectF,
    val score: Float,
    val classId: Int
)

data class NormalizedBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val score: Float,
    val classId: Int = 0
)

data class BFrameLayoutRegions(
    val headerBottomY: Int,
    val gridLeft: Int,
    val gridTop: Int,
    val gridRight: Int,
    val gridBottom: Int,
    val verifyTapX: Float,
    val verifyTapY: Float
)

data class CaptchaSolvePlan(
    val targetLabel: String,
    val rows: Int,
    val cols: Int,
    val selectedCells: List<Int>,
    val cellCenterPointsInBFrame: List<Pair<Float, Float>>,
    val verifyButtonInBFrame: Pair<Float, Float>,
    val usedOnnxModel: Boolean,
    val isDynamicNoneLeft: Boolean,
    val footerActionWord: String
)

class CaptchaSolverEngine(private val context: Context) {
    private val appContext = context.applicationContext
    private val sessions = mutableMapOf<String, OrtSession>()
    private var env: OrtEnvironment? = null

    private val textRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val imageLabeler by lazy {
        ImageLabeling.getClient(
            ImageLabelerOptions.Builder()
                .setConfidenceThreshold(0.32f)
                .build()
        )
    }

    private var scannedAssetModels = false
    private val discoveredAssetModels = mutableMapOf<String, String>()
    private val extractedFileModels = mutableMapOf<String, String>()

    private fun getOrtEnv(): OrtEnvironment? {
        if (env != null) return env
        return runCatching {
            OrtEnvironment.getEnvironment().also { env = it }
        }.getOrNull()
    }

    @Synchronized
    fun discoverBundledOnnxModels(): Map<String, String> {
        if (scannedAssetModels) return discoveredAssetModels
        scannedAssetModels = true
        val searchDirs = listOf("", "captcha", "models")
        for (dir in searchDirs) {
            val entries = runCatching { appContext.assets.list(dir) }.getOrNull() ?: continue
            for (file in entries) {
                val lower = file.lowercase()
                val assetPath = if (dir.isEmpty()) file else "$dir/$file"
                if (lower.endsWith(".onnx") || lower.endsWith(".ort")) {
                    val baseName = lower.substringBeforeLast('.')
                        .replace("_", " ")
                        .replace("-", " ")
                        .trim()
                    discoveredAssetModels[baseName] = assetPath
                } else if (lower == "autocaptcha.zip") {
                    extractOnnxModelsFromZip(assetPath)
                }
            }
        }
        return discoveredAssetModels
    }

    private fun extractOnnxModelsFromZip(zipAssetPath: String) {
        runCatching {
            val extractDir = File(appContext.cacheDir, "autocaptcha_models").apply { mkdirs() }
            appContext.assets.open(zipAssetPath).use { rawIn ->
                ZipInputStream(rawIn).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val entryName = entry.name.substringAfterLast('/')
                        val lower = entryName.lowercase()
                        if (!entry.isDirectory && (lower.endsWith(".onnx") || lower.endsWith(".ort"))) {
                            val outFile = File(extractDir, entryName)
                            if (!outFile.exists() || outFile.length() == 0L) {
                                outFile.outputStream().use { out -> zis.copyTo(out) }
                            }
                            if (outFile.exists() && outFile.length() > 0L) {
                                val baseName = lower.substringBeforeLast('.')
                                    .replace("_", " ")
                                    .replace("-", " ")
                                    .trim()
                                discoveredAssetModels[baseName] = outFile.absolutePath
                                extractedFileModels[outFile.absolutePath] = outFile.absolutePath
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
        }
    }

    fun loadBundledExtensionScript(): String? {
        val candidates = listOf("autocaptcha.js", "captcha/autocaptcha.js", "solver.js")
        for (path in candidates) {
            val text = runCatching {
                appContext.assets.open(path).bufferedReader().use { it.readText() }
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (text != null) return text
        }
        val zipCandidates = listOf("autocaptcha.zip", "captcha/autocaptcha.zip")
        for (zipPath in zipCandidates) {
            val found = runCatching {
                val scripts = mutableListOf<String>()
                appContext.assets.open(zipPath).use { rawIn ->
                    ZipInputStream(rawIn).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val name = entry.name.lowercase()
                            if (!entry.isDirectory && name.endsWith(".js") && !name.contains("background") && !name.contains("popup")) {
                                val content = zis.bufferedReader().readText()
                                if (content.isNotBlank()) scripts.add(content)
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                }
                scripts.takeIf { it.isNotEmpty() }?.joinToString("\n;\n")
            }.getOrNull()
            if (!found.isNullOrBlank()) return found
        }
        return null
    }

    fun loadModelFromAssets(name: String, assetPath: String): OrtSession? {
        sessions[name]?.let { return it }
        val ortEnv = getOrtEnv() ?: return null
        return runCatching {
            val filePath = extractedFileModels[assetPath]
            val modelBytes = if (filePath != null) {
                File(filePath).readBytes()
            } else {
                appContext.assets.open(assetPath).use { it.readBytes() }
            }
            val opts = OrtSession.SessionOptions()
            ortEnv.createSession(modelBytes, opts).also { sessions[name] = it }
        }.getOrNull()
    }

    private fun resolveSessionForLabel(targetLabel: String): OrtSession? {
        val models = discoverBundledOnnxModels()
        if (models.isEmpty()) return null
        val norm = targetLabel.lowercase().trim()
        val exact = models[norm]
            ?: models.entries.firstOrNull { (k, _) ->
                norm.contains(k) || k.contains(norm)
            }?.value
            ?: models["seg"]
            ?: models["yolo"]
            ?: models["yolov8"]
            ?: models["captcha"]
            ?: models.values.firstOrNull()
        return exact?.let { path -> loadModelFromAssets(norm.ifBlank { "default" }, path) }
    }

    private fun bitmapToChwFloatBuffer(bitmap: Bitmap, inputSize: Int = 640): FloatBuffer {
        val resized = if (bitmap.width == inputSize && bitmap.height == inputSize) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        }
        try {
            val channelSize = inputSize * inputSize
            val pixels = IntArray(channelSize)
            resized.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
            val buffer = FloatBuffer.allocate(3 * channelSize)
            for (i in 0 until channelSize) {
                val p = pixels[i]
                buffer.put(i, ((p shr 16) and 0xFF) / 255.0f)
                buffer.put(channelSize + i, ((p shr 8) and 0xFF) / 255.0f)
                buffer.put(2 * channelSize + i, (p and 0xFF) / 255.0f)
            }
            buffer.rewind()
            return buffer
        } finally {
            if (resized !== bitmap) {
                resized.recycle()
            }
        }
    }

    fun detectBoxes(
        session: OrtSession,
        gridBitmap: Bitmap,
        confThreshold: Float = 0.40f,
        inputSize: Int = 640
    ): List<DetectionBox> {
        val ortEnv = getOrtEnv() ?: return emptyList()
        val inputName = session.inputNames.iterator().next()
        val floatBuffer = bitmapToChwFloatBuffer(gridBitmap, inputSize)
        val shape = longArrayOf(1L, 3L, inputSize.toLong(), inputSize.toLong())

        return OnnxTensor.createTensor(ortEnv, floatBuffer, shape).use { tensor ->
            session.run(mapOf(inputName to tensor)).use { results ->
                val rawOutput = results[0].value
                val boxes = mutableListOf<DetectionBox>()
                val wScale = gridBitmap.width.toFloat()
                val hScale = gridBitmap.height.toFloat()

                if (rawOutput is Array<*> && rawOutput.isNotEmpty()) {
                    val batch0 = rawOutput[0]
                    if (batch0 is Array<*> && batch0.isNotEmpty()) {
                        val firstRow = batch0[0]
                        if (firstRow is FloatArray) {
                            val numRows = batch0.size
                            val numCols = firstRow.size
                            if (numRows in 5..128 && numCols > 100) {
                                // Transposed YOLOv8 shape: [1, 4+C, N]
                                for (col in 0 until numCols) {
                                    var bestScore = 0f
                                    var bestClass = 0
                                    for (ch in 4 until numRows) {
                                        val rowArr = batch0[ch] as? FloatArray ?: continue
                                        val s = rowArr[col]
                                        if (s > bestScore) {
                                            bestScore = s
                                            bestClass = ch - 4
                                        }
                                    }
                                    if (bestScore < confThreshold) continue
                                    val rawCx = (batch0[0] as FloatArray)[col]
                                    val rawCy = (batch0[1] as FloatArray)[col]
                                    val rawBw = (batch0[2] as FloatArray)[col]
                                    val rawBh = (batch0[3] as FloatArray)[col]
                                    boxes.add(
                                        scaleDetectionBox(
                                            rawCx, rawCy, rawBw, rawBh,
                                            wScale, hScale, inputSize, bestScore, bestClass
                                        )
                                    )
                                }
                            } else {
                                // Standard [1, N, 5+C] row-major shape
                                for (rowObj in batch0) {
                                    val row = rowObj as? FloatArray ?: continue
                                    if (row.size < 5) continue
                                    val objConf = row[4]
                                    var bestClass = 0
                                    var finalScore = objConf
                                    if (row.size > 5) {
                                        var maxCls = 0f
                                        for (c in 5 until row.size) {
                                            if (row[c] > maxCls) {
                                                maxCls = row[c]
                                                bestClass = c - 5
                                            }
                                        }
                                        finalScore = objConf * maxCls
                                    }
                                    if (finalScore < confThreshold) continue
                                    boxes.add(
                                        scaleDetectionBox(
                                            row[0], row[1], row[2], row[3],
                                            wScale, hScale, inputSize, finalScore, bestClass
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
                boxes
            }
        }
    }

    private fun scaleDetectionBox(
        rawCx: Float,
        rawCy: Float,
        rawBw: Float,
        rawBh: Float,
        wScale: Float,
        hScale: Float,
        inputSize: Int,
        score: Float,
        classId: Int
    ): DetectionBox {
        val normalized = rawCx <= 1.5f && rawCy <= 1.5f && rawBw <= 1.5f && rawBh <= 1.5f
        val cx = if (normalized) rawCx * wScale else (rawCx / inputSize) * wScale
        val cy = if (normalized) rawCy * hScale else (rawCy / inputSize) * hScale
        val bw = if (normalized) rawBw * wScale else (rawBw / inputSize) * wScale
        val bh = if (normalized) rawBh * hScale else (rawBh / inputSize) * hScale
        val left = max(0f, cx - bw / 2f)
        val top = max(0f, cy - bh / 2f)
        val right = min(wScale, cx + bw / 2f)
        val bottom = min(hScale, cy + bh / 2f)
        return DetectionBox(RectF(left, top, right, bottom), score, classId)
    }

    fun mapBoxesToGridCells(
        boxes: List<DetectionBox>,
        imgWidth: Int,
        imgHeight: Int,
        rows: Int = 3,
        cols: Int = 3
    ): List<Int> {
        val normBoxes = boxes.map { b ->
            NormalizedBox(
                left = b.rect.left / imgWidth.coerceAtLeast(1),
                top = b.rect.top / imgHeight.coerceAtLeast(1),
                right = b.rect.right / imgWidth.coerceAtLeast(1),
                bottom = b.rect.bottom / imgHeight.coerceAtLeast(1),
                score = b.score,
                classId = b.classId
            )
        }
        return computeGridCellsForNormalizedBoxes(normBoxes, rows, cols)
    }

    fun getCellCenterPoint(
        cellIndex: Int,
        gridLeft: Float,
        gridTop: Float,
        gridWidth: Float,
        gridHeight: Float,
        rows: Int = 3,
        cols: Int = 3
    ): Pair<Float, Float> = computeCellCenterPoint(cellIndex, gridLeft, gridTop, gridWidth, gridHeight, rows, cols)

    suspend fun solveChallengeFromBitmap(
        bframeBitmap: Bitmap,
        previouslyTappedCells: Set<Int> = emptySet()
    ): CaptchaSolvePlan? {
        if (bframeBitmap.width < 60 || bframeBitmap.height < 80) return null
        val layout = detectBFrameRegions(bframeBitmap)

        val headerH = layout.headerBottomY.coerceIn(20, (bframeBitmap.height * 0.45f).toInt())
        val headerBitmap = Bitmap.createBitmap(bframeBitmap, 0, 0, bframeBitmap.width, headerH)
        val ocrHeaderText = try {
            runTextOcr(headerBitmap).lowercase()
        } finally {
            headerBitmap.recycle()
        }

        val footerStartY = layout.gridBottom.coerceIn(headerH, bframeBitmap.height - 8)
        val footerH = (bframeBitmap.height - footerStartY).coerceAtLeast(8)
        val footerBitmap = Bitmap.createBitmap(
            bframeBitmap,
            bframeBitmap.width / 2,
            footerStartY,
            bframeBitmap.width - bframeBitmap.width / 2,
            footerH
        )
        val footerText = try {
            runTextOcr(footerBitmap).lowercase()
        } finally {
            footerBitmap.recycle()
        }

        val targetLabel = extractTargetLabel(ocrHeaderText)
        val is4x4 = ocrHeaderText.contains("squares") || ocrHeaderText.contains("select all squares")
        val rows = if (is4x4) 4 else 3
        val cols = if (is4x4) 4 else 3
        val isDynamicNoneLeft = ocrHeaderText.contains("none left") || ocrHeaderText.contains("once there are none")
        val footerAction = when {
            footerText.contains("next") -> "NEXT"
            footerText.contains("skip") -> "SKIP"
            else -> "VERIFY"
        }

        val gridW = (layout.gridRight - layout.gridLeft).coerceAtLeast(24)
        val gridH = (layout.gridBottom - layout.gridTop).coerceAtLeast(24)
        val gridBitmap = Bitmap.createBitmap(
            bframeBitmap,
            layout.gridLeft.coerceIn(0, bframeBitmap.width - gridW),
            layout.gridTop.coerceIn(0, bframeBitmap.height - gridH),
            gridW,
            gridH
        )

        val selectedCells: List<Int>
        var usedOnnx = false
        try {
            val onnxSession = resolveSessionForLabel(targetLabel)
            if (onnxSession != null) {
                val boxes = detectBoxes(onnxSession, gridBitmap, confThreshold = 0.36f)
                val onnxCells = mapBoxesToGridCells(boxes, gridBitmap.width, gridBitmap.height, rows, cols)
                    .filterNot { !isDynamicNoneLeft && it in previouslyTappedCells }
                if (onnxCells.isNotEmpty()) {
                    usedOnnx = true
                    selectedCells = onnxCells
                } else {
                    selectedCells = classifyGridTilesWithMlKit(
                        gridBitmap = gridBitmap,
                        targetLabel = targetLabel,
                        rows = rows,
                        cols = cols,
                        skipCells = if (isDynamicNoneLeft) emptySet() else previouslyTappedCells
                    )
                }
            } else {
                selectedCells = classifyGridTilesWithMlKit(
                    gridBitmap = gridBitmap,
                    targetLabel = targetLabel,
                    rows = rows,
                    cols = cols,
                    skipCells = if (isDynamicNoneLeft) emptySet() else previouslyTappedCells
                )
            }
        } finally {
            gridBitmap.recycle()
        }

        val points = selectedCells.map { idx ->
            getCellCenterPoint(
                cellIndex = idx,
                gridLeft = layout.gridLeft.toFloat(),
                gridTop = layout.gridTop.toFloat(),
                gridWidth = gridW.toFloat(),
                gridHeight = gridH.toFloat(),
                rows = rows,
                cols = cols
            )
        }

        return CaptchaSolvePlan(
            targetLabel = targetLabel,
            rows = rows,
            cols = cols,
            selectedCells = selectedCells,
            cellCenterPointsInBFrame = points,
            verifyButtonInBFrame = layout.verifyTapX to layout.verifyTapY,
            usedOnnxModel = usedOnnx,
            isDynamicNoneLeft = isDynamicNoneLeft,
            footerActionWord = footerAction
        )
    }

    private suspend fun classifyGridTilesWithMlKit(
        gridBitmap: Bitmap,
        targetLabel: String,
        rows: Int,
        cols: Int,
        skipCells: Set<Int>
    ): List<Int> {
        val synonyms = LABEL_SYNONYMS[targetLabel] ?: listOf(targetLabel)
        val cellW = gridBitmap.width.toFloat() / cols
        val cellH = gridBitmap.height.toFloat() / rows
        val scores = mutableListOf<Pair<Int, Float>>()

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                if (idx in skipCells) continue

                val padX = (cellW * 0.05f).toInt()
                val padY = (cellH * 0.05f).toInt()
                val x = (c * cellW + padX).toInt().coerceIn(0, gridBitmap.width - 8)
                val y = (r * cellH + padY).toInt().coerceIn(0, gridBitmap.height - 8)
                val w = (cellW - padX * 2).toInt().coerceIn(8, gridBitmap.width - x)
                val h = (cellH - padY * 2).toInt().coerceIn(8, gridBitmap.height - y)

                val cellRaw = Bitmap.createBitmap(gridBitmap, x, y, w, h)
                val cellUpscaled = if (w < 224 || h < 224) {
                    Bitmap.createScaledBitmap(cellRaw, 224, 224, true)
                } else {
                    cellRaw
                }
                val labels = try {
                    runImageLabels(cellUpscaled)
                } finally {
                    if (cellUpscaled !== cellRaw) cellUpscaled.recycle()
                    cellRaw.recycle()
                }

                var bestMatch = 0f
                for ((labelText, conf) in labels) {
                    val lower = labelText.lowercase()
                    for ((rank, syn) in synonyms.withIndex()) {
                        if (lower == syn || lower.contains(syn) || syn.contains(lower)) {
                            val weight = if (rank == 0) 1.0f else if (rank <= 3) 0.92f else 0.78f
                            bestMatch = max(bestMatch, conf * weight)
                        }
                    }
                }
                if (bestMatch >= 0.28f) {
                    scores.add(idx to bestMatch)
                }
            }
        }
        return scores.sortedByDescending { it.second }.map { it.first }
    }

    private suspend fun runTextOcr(bitmap: Bitmap): String =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            textRecognizer.process(input)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result.text.orEmpty())
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume("")
                }
        }

    private suspend fun runImageLabels(bitmap: Bitmap): List<Pair<String, Float>> =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            imageLabeler.process(input)
                .addOnSuccessListener { labels ->
                    if (cont.isActive) {
                        cont.resume(labels.map { it.text to it.confidence })
                    }
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }

    fun close() {
        runCatching { sessions.values.forEach { it.close() } }
        sessions.clear()
        runCatching { env?.close() }
        env = null
        runCatching { textRecognizer.close() }
        runCatching { imageLabeler.close() }
    }

    companion object {
        private val SUPPORTED_LABELS = listOf(
            "traffic light",
            "fire hydrant",
            "parking meter",
            "palm tree",
            "crosswalk",
            "motorcycle",
            "bicycle",
            "stair",
            "bridge",
            "chimney",
            "tractor",
            "bus",
            "boat",
            "taxi",
            "mountain",
            "car"
        )

        private val LABEL_SYNONYMS: Map<String, List<String>> = mapOf(
            "car" to listOf("car", "automobile", "sedan", "vehicle", "motor vehicle", "land vehicle", "taxi", "cab", "van", "suv", "truck", "pickup", "wheel", "tire"),
            "bus" to listOf("bus", "school bus", "tour bus", "coach", "minibus", "public transport", "transit", "vehicle"),
            "bicycle" to listOf("bicycle", "bike", "cycling", "mountain bike", "bicycle wheel", "wheel", "handlebar"),
            "motorcycle" to listOf("motorcycle", "motorbike", "scooter", "moped", "motorcycling", "dirt bike", "helmet"),
            "traffic light" to listOf("traffic light", "stoplight", "signal", "traffic sign", "street light", "lamp"),
            "crosswalk" to listOf("crosswalk", "pedestrian crossing", "zebra crossing", "road", "asphalt", "street", "lane", "stripe"),
            "fire hydrant" to listOf("fire hydrant", "hydrant", "fireplug", "valve"),
            "stair" to listOf("stairs", "staircase", "step", "steps", "handrail", "banister", "escalator"),
            "bridge" to listOf("bridge", "overpass", "viaduct", "arch", "suspension bridge"),
            "boat" to listOf("boat", "ship", "watercraft", "ferry", "yacht", "sailboat", "canoe", "vessel"),
            "chimney" to listOf("chimney", "smokestack", "roof", "brick", "house"),
            "tractor" to listOf("tractor", "agricultural", "farm", "heavy equipment", "vehicle"),
            "palm tree" to listOf("palm tree", "palm", "tree", "coconut", "plant"),
            "parking meter" to listOf("parking meter", "meter", "pole", "post"),
            "taxi" to listOf("taxi", "cab", "car", "sedan", "vehicle"),
            "mountain" to listOf("mountain", "hill", "ridge", "peak", "highland", "valley")
        )

        fun extractTargetLabel(promptText: String): String {
            val lower = promptText.lowercase()
                .replace('\n', ' ')
                .replace(Regex("\\s+"), " ")
                .trim()
            if (lower.isBlank()) return "unknown"
            return when {
                lower.contains("cars") || lower.contains("car") || lower.contains("vehicle") -> "car"
                lower.contains("buses") || lower.contains("bus") -> "bus"
                lower.contains("bicycles") || lower.contains("bicycle") || lower.contains("bike") -> "bicycle"
                lower.contains("motorcycles") || lower.contains("motorcycle") || lower.contains("motorbike") -> "motorcycle"
                lower.contains("traffic light") -> "traffic light"
                lower.contains("crosswalk") || lower.contains("pedestrian") -> "crosswalk"
                lower.contains("hydrant") -> "fire hydrant"
                lower.contains("stair") -> "stair"
                lower.contains("bridge") -> "bridge"
                lower.contains("boat") || lower.contains("ship") -> "boat"
                lower.contains("chimney") -> "chimney"
                lower.contains("tractor") -> "tractor"
                lower.contains("palm") -> "palm tree"
                lower.contains("parking meter") -> "parking meter"
                lower.contains("taxi") -> "taxi"
                lower.contains("mountain") || lower.contains("hill") -> "mountain"
                else -> SUPPORTED_LABELS.firstOrNull { lower.contains(it) } ?: "unknown"
            }
        }

        fun computeGridCellsForNormalizedBoxes(
            boxes: List<NormalizedBox>,
            rows: Int = 3,
            cols: Int = 3
        ): List<Int> {
            val cellW = 1.0f / cols.coerceAtLeast(1)
            val cellH = 1.0f / rows.coerceAtLeast(1)
            val matched = linkedSetOf<Int>()
            for (box in boxes) {
                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val cx1 = c * cellW
                        val cy1 = r * cellH
                        val cx2 = (c + 1) * cellW
                        val cy2 = (r + 1) * cellH
                        val interX1 = max(box.left, cx1)
                        val interY1 = max(box.top, cy1)
                        val interX2 = min(box.right, cx2)
                        val interY2 = min(box.bottom, cy2)
                        if (interX2 > interX1 && interY2 > interY1) {
                            matched.add(r * cols + c)
                        }
                    }
                }
            }
            return matched.toList()
        }

        fun computeCellCenterPoint(
            cellIndex: Int,
            gridLeft: Float,
            gridTop: Float,
            gridWidth: Float,
            gridHeight: Float,
            rows: Int = 3,
            cols: Int = 3
        ): Pair<Float, Float> {
            val r = cellIndex / cols.coerceAtLeast(1)
            val c = cellIndex % cols.coerceAtLeast(1)
            val cellW = gridWidth / cols.coerceAtLeast(1)
            val cellH = gridHeight / rows.coerceAtLeast(1)
            val tapX = gridLeft + (c + 0.5f) * cellW
            val tapY = gridTop + (r + 0.5f) * cellH
            return tapX to tapY
        }

        fun detectBFrameRegions(bframeBitmap: Bitmap): BFrameLayoutRegions {
            val w = bframeBitmap.width
            val h = bframeBitmap.height
            val sampleCols = listOf((w * 0.16f).toInt(), (w * 0.28f).toInt(), (w * 0.40f).toInt())
                .map { it.coerceIn(0, w - 1) }

            fun isRecaptchaBlue(pixel: Int): Boolean {
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                return b >= 165 && (b - r) >= 65 && r <= 105
            }

            var detectedHeaderBottom = -1
            var inBlueHeader = false
            val maxHeaderScanY = (h * 0.44f).toInt().coerceIn(10, h - 1)
            for (y in 0 until maxHeaderScanY) {
                val blueHits = sampleCols.count { x -> isRecaptchaBlue(bframeBitmap.getPixel(x, y)) }
                if (blueHits >= 2) {
                    inBlueHeader = true
                    detectedHeaderBottom = y
                } else if (inBlueHeader && y > detectedHeaderBottom + 4) {
                    break
                }
            }

            val headerBottomY = if (detectedHeaderBottom in (h * 0.14f).toInt()..(h * 0.42f).toInt()) {
                detectedHeaderBottom + 2
            } else {
                (h * 0.27f).toInt()
            }

            val gridLeft = (w * 0.035f).toInt().coerceAtLeast(2)
            val gridRight = (w * 0.965f).toInt().coerceAtMost(w - 2)
            val gridTop = (headerBottomY + (w * 0.015f).toInt()).coerceAtMost(h - 40)
            val squareHeight = gridRight - gridLeft
            val gridBottom = (gridTop + squareHeight).coerceAtMost((h * 0.875f).toInt())

            // Locate blue VERIFY / NEXT / SKIP button in footer region
            var sumX = 0L
            var sumY = 0L
            var blueCount = 0L
            val scanTop = (gridBottom + 4).coerceAtMost(h - 4)
            val scanLeft = (w * 0.48f).toInt().coerceIn(0, w - 2)
            for (y in scanTop until h step 2) {
                for (x in scanLeft until w step 2) {
                    if (isRecaptchaBlue(bframeBitmap.getPixel(x, y))) {
                        sumX += x
                        sumY += y
                        blueCount++
                    }
                }
            }
            val verifyX = if (blueCount >= 20L) {
                (sumX.toFloat() / blueCount).coerceIn(w * 0.55f, w * 0.94f)
            } else {
                w * 0.77f
            }
            val verifyY = if (blueCount >= 20L) {
                (sumY.toFloat() / blueCount).coerceIn(gridBottom.toFloat() + 6f, h - 6f)
            } else {
                (gridBottom + h) * 0.5f
            }

            return BFrameLayoutRegions(
                headerBottomY = headerBottomY,
                gridLeft = gridLeft,
                gridTop = gridTop,
                gridRight = gridRight,
                gridBottom = gridBottom,
                verifyTapX = verifyX,
                verifyTapY = verifyY
            )
        }
    }
}
