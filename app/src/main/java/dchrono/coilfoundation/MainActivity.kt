package dchrono.coilfoundation

import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object ChronoCrypto {
    private const val SALT = "DigiBand_Chronometer_Salt_2026"

    fun generateSecretKey(context: Context): ByteArray {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown"
        val uid = "$androidId-${Build.MODEL}-${Build.USER}"
        val spec = PBEKeySpec(uid.toCharArray(), SALT.toByteArray(Charsets.UTF_8), 100_000, 256)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun xorTransform(data: ByteArray, key: ByteArray): ByteArray {
        return ByteArray(data.size) { i -> (data[i].toInt() xor key[i % key.size].toInt()).toByte() }
    }

    private fun hmacSha256(data: ByteArray, key: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun packAndEncrypt(jsonString: String, key: ByteArray): String {
        val raw = jsonString.toByteArray(Charsets.UTF_8)
        val deflater = Deflater().apply {
            setInput(raw)
            finish()
        }
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            bos.write(buf, 0, deflater.deflate(buf))
        }
        deflater.end()

        val encrypted = xorTransform(bos.toByteArray(), key)
        val signature = hmacSha256(encrypted, key)
        return Base64.encodeToString(signature + encrypted, Base64.NO_WRAP)
    }

    fun unpackAndDecrypt(b64: String, key: ByteArray): String {
        val payload = Base64.decode(b64, Base64.NO_WRAP)
        require(payload.size >= 32)
        val sig = payload.copyOfRange(0, 32)
        val enc = payload.copyOfRange(32, payload.size)
        val expected = hmacSha256(enc, key)
        require(sig.contentEquals(expected))

        val compressed = xorTransform(enc, key)
        val inflater = Inflater().apply { setInput(compressed) }
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!inflater.finished()) {
            val count = inflater.inflate(buf)
            if (count == 0 && inflater.needsInput()) break
            bos.write(buf, 0, count)
        }
        inflater.end()
        return bos.toString("UTF-8")
    }
}

class ChronoSound(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(4)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val clickId = loadRaw(context, "click")
    private val tickId = loadRaw(context, "tick")
    private val upId = loadRaw(context, "up")

    private fun loadRaw(context: Context, name: String): Int {
        val resId = context.resources.getIdentifier(name, "raw", context.packageName)
        return if (resId != 0) pool.load(context, resId, 1) else 0
    }

    fun click() {
        if (clickId != 0) pool.play(clickId, 1f, 1f, 1, 0, 1f)
    }

    fun tick() {
        if (tickId != 0) pool.play(tickId, 0.7f, 0.7f, 1, 0, 1f)
    }

    fun up() {
        if (upId != 0) pool.play(upId, 1f, 1f, 1, 0, 1f)
    }

    fun release() {
        pool.release()
    }
}

private enum class ChronoIcon {
    PLAY, PAUSE, LAP, RESET, SAVE, LOAD, EXIT
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ChronoScreen()
        }
    }
}

@Composable
fun ChronoScreen() {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    val saveRootDir = remember { File(context.filesDir, "saves/records") }
    val secretKey = remember { ChronoCrypto.generateSecretKey(context) }
    val sound = remember { ChronoSound(context) }
    DisposableEffect(Unit) { onDispose { sound.release() } }

    var isRunning by remember { mutableStateOf(false) }
    var startTime by remember { mutableLongStateOf(0L) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var displayMs by remember { mutableLongStateOf(0L) }
    var lastSecond by remember { mutableIntStateOf(-1) }
    var laps by remember { mutableStateOf(listOf<String>()) }
    var activeInfo by remember { mutableStateOf("") }
    var currentSaveFile by remember { mutableStateOf<File?>(null) }
    var showLoadDialog by remember { mutableStateOf(false) }
    var saveFiles by remember { mutableStateOf(listOf<File>()) }

    LaunchedEffect(isRunning) {
        while (isRunning) {
            val total = elapsedMs + (SystemClock.elapsedRealtime() - startTime)
            displayMs = total
            val sec = ((total / 1000L) % 60L).toInt()
            if (sec != lastSecond) {
                if (lastSecond != -1) sound.tick()
                lastSecond = sec
            }
            delay(16L)
        }
    }

    fun currentTotalMs(): Long {
        return if (isRunning) elapsedMs + (SystemClock.elapsedRealtime() - startTime) else elapsedMs
    }

    fun resetAll(playSound: Boolean = true) {
        if (playSound) sound.click()
        isRunning = false
        startTime = 0L
        elapsedMs = 0L
        displayMs = 0L
        lastSecond = -1
        laps = emptyList()
        currentSaveFile = null
        activeInfo = ""
    }

    fun toggleRun() {
        if (isRunning) {
            isRunning = false
            elapsedMs += SystemClock.elapsedRealtime() - startTime
            displayMs = elapsedMs
        } else {
            isRunning = true
            startTime = SystemClock.elapsedRealtime()
        }
    }

    fun addLap() {
        sound.click()
        val total = currentTotalMs()
        if (isRunning || total > 0L) {
            laps = laps + formatTime(total)
        }
    }

    fun saveRecord() {
        sound.click()
        val total = currentTotalMs()
        val formatted = formatTime(total)

        val target = currentSaveFile ?: run {
            val dateFolder = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date())
            val dirPath = File(saveRootDir, dateFolder)
            dirPath.mkdirs()

            val timeStr = SimpleDateFormat("HH-mm", Locale.US).format(Date())
            var candidate = File(dirPath, "$timeStr.json")
            var idx = 1
            while (candidate.exists()) {
                candidate = File(dirPath, "${timeStr}_$idx.json")
                idx++
            }
            candidate
        }

        val core = JSONObject()
            .put("elapsed_seconds", total / 1000.0)
            .put("formatted_time", formatted)
        val lapsJson = JSONArray(laps)

        val container = JSONObject()
            .put("created_at", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .put("dat_stream", ChronoCrypto.packAndEncrypt(core.toString(), secretKey))
            .put("bin_stream", ChronoCrypto.packAndEncrypt(lapsJson.toString(), secretKey))

        target.parentFile?.mkdirs()
        target.writeText(container.toString(4), Charsets.UTF_8)
        resetAll(playSound = false)
        val rel = target.relativeToOrSelf(saveRootDir).path
        activeInfo = "Active Save: $rel"
    }

    fun openSavePicker() {
        sound.click()
        saveRootDir.mkdirs()
        saveFiles = saveRootDir.walkTopDown()
            .filter { it.isFile && it.extension.equals("json", ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .toList()
        showLoadDialog = true
    }

    fun loadFromFile(file: File) {
        try {
            val container = JSONObject(file.readText(Charsets.UTF_8))
            val core = JSONObject(ChronoCrypto.unpackAndDecrypt(container.getString("dat_stream"), secretKey))
            val arr = JSONArray(ChronoCrypto.unpackAndDecrypt(container.getString("bin_stream"), secretKey))
            val loadedLaps = List(arr.length()) { arr.getString(it) }

            isRunning = false
            elapsedMs = (core.optDouble("elapsed_seconds", 0.0) * 1000.0).toLong()
            startTime = 0L
            displayMs = elapsedMs
            laps = loadedLaps
            currentSaveFile = file
            lastSecond = -1
            val rel = file.relativeToOrSelf(saveRootDir).path
            activeInfo = "Active Save: $rel"
        } catch (_: Exception) {
            activeInfo = "Failed to load"
        }
    }

    if (showLoadDialog) {
        Dialog(onDismissRequest = { showLoadDialog = false }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Color(0xFF0B0B0F),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.22f))
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "saves/records",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    if (saveFiles.isEmpty()) {
                        Text(
                            text = "No save files found.",
                            color = Color(0xFF888888),
                            fontSize = 13.sp
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 280.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(saveFiles, key = { it.absolutePath }) { file ->
                                val rel = file.relativeToOrSelf(saveRootDir).path
                                Surface(
                                    onClick = {
                                        sound.click()
                                        showLoadDialog = false
                                        loadFromFile(file)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.White.copy(alpha = 0.06f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = rel,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .systemBarsPadding()
            .padding(horizontal = if (isLandscape) 28.dp else 20.dp, vertical = if (isLandscape) 14.dp else 20.dp)
    ) {
        if (isLandscape) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeInfo,
                            color = Color(0xFF666666),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Light,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LiquidIconButton(ChronoIcon.SAVE, 44.dp) { saveRecord() }
                            LiquidIconButton(ChronoIcon.LOAD, 44.dp) { openSavePicker() }
                            LiquidIconButton(ChronoIcon.EXIT, 44.dp) {
                                sound.up()
                                (context as? ComponentActivity)?.finish()
                            }
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = formatTime(displayMs),
                            color = Color.White,
                            fontSize = 44.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.SansSerif,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        LapsList(laps = laps, maxHeight = 96.dp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LiquidIconButton(ChronoIcon.RESET, 56.dp) { resetAll() }
                        LiquidIconButton(if (isRunning) ChronoIcon.PAUSE else ChronoIcon.PLAY, 68.dp) { toggleRun() }
                        LiquidIconButton(ChronoIcon.LAP, 56.dp) { addLap() }
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = activeInfo,
                        color = Color(0xFF666666),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Light,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiquidIconButton(ChronoIcon.SAVE, 44.dp) { saveRecord() }
                        LiquidIconButton(ChronoIcon.LOAD, 44.dp) { openSavePicker() }
                        LiquidIconButton(ChronoIcon.EXIT, 44.dp) {
                            sound.up()
                            (context as? ComponentActivity)?.finish()
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = formatTime(displayMs),
                        color = Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.SansSerif,
                        maxLines = 1,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(22.dp))
                    LapsList(laps = laps, maxHeight = 160.dp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LiquidIconButton(ChronoIcon.RESET, 64.dp) { resetAll() }
                    LiquidIconButton(if (isRunning) ChronoIcon.PAUSE else ChronoIcon.PLAY, 80.dp) { toggleRun() }
                    LiquidIconButton(ChronoIcon.LAP, 64.dp) { addLap() }
                }
            }
        }
    }
}

@Composable
private fun LapsList(laps: List<String>, maxHeight: Dp) {
    val recent = laps.takeLast(5)
    val offset = (laps.size - recent.size).coerceAtLeast(0)
    LazyColumn(
        modifier = Modifier.heightIn(max = maxHeight),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(recent.indices.toList()) { idx ->
            Text(
                text = "Lap ${offset + idx + 1}: ${recent[idx]}",
                color = Color(0xFF888888),
                fontSize = 15.sp,
                fontWeight = FontWeight.Light,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LiquidIconButton(
    icon: ChronoIcon,
    size: Dp,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "liquid_scale")

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.05f),
                        Color.Transparent
                    )
                )
            )
            .border(
                BorderStroke(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.55f),
                            Color.White.copy(alpha = 0.14f),
                            Color.White.copy(alpha = 0.06f)
                        )
                    )
                ),
                shape = CircleShape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Canvas(modifier = Modifier.size(size * 0.42f)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = w * 0.10f
            val tint = Color.White

            when (icon) {
                ChronoIcon.PLAY -> {
                    val path = Path().apply {
                        moveTo(w * 0.24f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.50f)
                        lineTo(w * 0.24f, h * 0.84f)
                        close()
                    }
                    drawPath(path, color = tint)
                }
                ChronoIcon.PAUSE -> {
                    val barW = w * 0.22f
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.20f, h * 0.18f),
                        size = Size(barW, h * 0.64f),
                        cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f)
                    )
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.58f, h * 0.18f),
                        size = Size(barW, h * 0.64f),
                        cornerRadius = CornerRadius(barW * 0.35f, barW * 0.35f)
                    )
                }
                ChronoIcon.LAP -> {
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.24f, h * 0.16f),
                        end = Offset(w * 0.24f, h * 0.88f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    val flag = Path().apply {
                        moveTo(w * 0.24f, h * 0.18f)
                        lineTo(w * 0.84f, h * 0.32f)
                        lineTo(w * 0.68f, h * 0.50f)
                        lineTo(w * 0.24f, h * 0.60f)
                        close()
                    }
                    drawPath(flag, color = tint)
                }
                ChronoIcon.RESET -> {
                    drawArc(
                        color = tint,
                        startAngle = 35f,
                        sweepAngle = 290f,
                        useCenter = false,
                        topLeft = Offset(w * 0.16f, h * 0.16f),
                        size = Size(w * 0.68f, h * 0.68f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    val arrow = Path().apply {
                        moveTo(w * 0.78f, h * 0.16f)
                        lineTo(w * 0.84f, h * 0.42f)
                        lineTo(w * 0.58f, h * 0.36f)
                        close()
                    }
                    drawPath(arrow, color = tint)
                }
                ChronoIcon.SAVE -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.18f, h * 0.16f),
                        size = Size(w * 0.64f, h * 0.68f),
                        cornerRadius = CornerRadius(w * 0.10f, w * 0.10f),
                        style = Stroke(width = stroke)
                    )
                    drawRect(
                        color = tint,
                        topLeft = Offset(w * 0.32f, h * 0.18f),
                        size = Size(w * 0.36f, h * 0.22f)
                    )
                }
                ChronoIcon.LOAD -> {
                    val folder = Path().apply {
                        moveTo(w * 0.14f, h * 0.30f)
                        lineTo(w * 0.44f, h * 0.30f)
                        lineTo(w * 0.52f, h * 0.38f)
                        lineTo(w * 0.86f, h * 0.38f)
                        lineTo(w * 0.86f, h * 0.80f)
                        lineTo(w * 0.14f, h * 0.80f)
                        close()
                    }
                    drawPath(folder, color = tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
                }
                ChronoIcon.EXIT -> {
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.24f, h * 0.24f),
                        end = Offset(w * 0.76f, h * 0.76f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.76f, h * 0.24f),
                        end = Offset(w * 0.24f, h * 0.76f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

private fun formatTime(totalMs: Long): String {
    val hrs = totalMs / 3_600_000L
    val mins = (totalMs % 3_600_000L) / 60_000L
    val secs = (totalMs % 60_000L) / 1_000L
    val millis = totalMs % 1_000L
    return String.format(Locale.US, "%02d:%02d:%02d.%03d", hrs, mins, secs, millis)
}
