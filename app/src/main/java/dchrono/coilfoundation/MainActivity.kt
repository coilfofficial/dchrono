package dchrono.coilfoundation

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    fun release() {
        pool.release()
    }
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

    fun resetAll() {
        sound.click()
        isRunning = false
        startTime = 0L
        elapsedMs = 0L
        displayMs = 0L
        lastSecond = -1
        laps = emptyList()
        currentSaveFile = null
        activeInfo = ""
    }

    fun saveRecord() {
        sound.click()
        val total = if (isRunning) elapsedMs + (SystemClock.elapsedRealtime() - startTime) else elapsedMs
        val formatted = formatTime(total)
        val dateDir = SimpleDateFormat("dd-MM-yyyy", Locale.US).format(Date())
        val saveDir = File(context.filesDir, "saves/records/$dateDir")
        saveDir.mkdirs()

        val target = currentSaveFile ?: run {
            val hm = SimpleDateFormat("HH-mm", Locale.US).format(Date())
            var f = File(saveDir, "$hm.json")
            var idx = 1
            while (f.exists()) {
                f = File(saveDir, "${hm}_$idx.json")
                idx++
            }
            f
        }

        val core = JSONObject()
            .put("elapsed_seconds", total / 1000.0)
            .put("formatted_time", formatted)
        val lapsJson = JSONArray(laps)

        val container = JSONObject()
            .put("created_at", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            .put("dat_stream", ChronoCrypto.packAndEncrypt(core.toString(), secretKey))
            .put("bin_stream", ChronoCrypto.packAndEncrypt(lapsJson.toString(), secretKey))

        target.writeText(container.toString(4), Charsets.UTF_8)
        resetAll()
        activeInfo = "Saved: ${target.name}"
    }

    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return@rememberLauncherForActivityResult
            val container = JSONObject(text)
            val core = JSONObject(ChronoCrypto.unpackAndDecrypt(container.getString("dat_stream"), secretKey))
            val arr = JSONArray(ChronoCrypto.unpackAndDecrypt(container.getString("bin_stream"), secretKey))
            val loadedLaps = List(arr.length()) { arr.getString(it) }

            isRunning = false
            elapsedMs = (core.optDouble("elapsed_seconds", 0.0) * 1000.0).toLong()
            displayMs = elapsedMs
            laps = loadedLaps
            activeInfo = "Loaded Save"
        } catch (_: Exception) {
            activeInfo = "Failed to load"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF05050A), Color(0xFF000000), Color(0xFF080A12))
                )
            )
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = activeInfo,
                color = Color(0xFF666670),
                fontSize = 13.sp,
                fontWeight = FontWeight.Light
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassPillButton("Save") { saveRecord() }
                GlassPillButton("Load") {
                    sound.click()
                    openDoc.launch(arrayOf("application/json", "*/*"))
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 80.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = formatTime(displayMs),
                color = Color.White,
                fontSize = 46.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(28.dp))

            LazyColumn(
                modifier = Modifier.heightIn(max = 180.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val recent = laps.takeLast(5)
                val offset = (laps.size - recent.size).coerceAtLeast(0)
                itemsIndexed(recent) { idx, lap ->
                    Text(
                        text = "Lap ${offset + idx + 1}: $lap",
                        color = Color(0xFF9A9AA6),
                        fontSize = 16.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LiquidGlassCircleButton(
                label = "Reset",
                size = 78.dp,
                tint = Color(0xFFFF3B30),
                onClick = { resetAll() }
            )

            LiquidGlassCircleButton(
                label = if (isRunning) "Stop" else "Start",
                size = 98.dp,
                tint = if (isRunning) Color(0xFFFF9F0A) else Color(0xFF30D158),
                onClick = {
                    if (isRunning) {
                        isRunning = false
                        elapsedMs += SystemClock.elapsedRealtime() - startTime
                        displayMs = elapsedMs
                    } else {
                        isRunning = true
                        startTime = SystemClock.elapsedRealtime()
                    }
                }
            )

            LiquidGlassCircleButton(
                label = "Lap",
                size = 78.dp,
                tint = Color(0xFF0A84FF),
                onClick = {
                    sound.click()
                    if (isRunning || elapsedMs > 0L) {
                        laps = laps + formatTime(displayMs)
                    }
                }
            )
        }
    }
}

@Composable
fun LiquidGlassCircleButton(
    label: String,
    size: Dp,
    tint: Color,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.92f else 1f, label = "press")

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .scale(scale)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.24f),
                        tint.copy(alpha = 0.22f),
                        tint.copy(alpha = 0.08f)
                    )
                )
            )
            .border(
                BorderStroke(
                    width = 1.25.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.65f),
                            tint.copy(alpha = 0.35f),
                            Color.White.copy(alpha = 0.12f)
                        )
                    )
                ),
                shape = CircleShape
            )
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = if (size >= 90.dp) 17.sp else 14.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
fun GlassPillButton(label: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f))
    ) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.9f),
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

private fun formatTime(totalMs: Long): String {
    val hrs = totalMs / 3_600_000L
    val mins = (totalMs % 3_600_000L) / 60_000L
    val secs = (totalMs % 60_000L) / 1_000L
    val millis = totalMs % 1_000L
    return String.format(Locale.US, "%02d:%02d:%02d.%03d", hrs, mins, secs, millis)
}
