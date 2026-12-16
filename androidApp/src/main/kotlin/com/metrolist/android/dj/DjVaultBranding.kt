package com.metrolist.android.dj

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class DjBoothTheme(
    val label: String,
    val chassis: Color,
    val plate: Color,
    val deckA: Color,
    val deckB: Color,
    val master: Color,
) {
    CYBER_CLUB("CYBER", Color(0xFF080A0F), Color(0xFF141B27), Color(0xFF00E5FF), Color(0xFFFF7043), Color(0xFF00E676)),
    AFTERHOURS("CLUB", Color(0xFF090611), Color(0xFF181126), Color(0xFFFF2E93), Color(0xFF9D4EDD), Color(0xFF00F5D4)),
    HOUSE_GOLD("GOLD", Color(0xFF0D0A06), Color(0xFF1E1810), Color(0xFFFFC857), Color(0xFFE63946), Color(0xFF2EC4B6)),
    STEALTH("STEALTH", Color(0xFF06090B), Color(0xFF11171D), Color(0xFFE2E8F0), Color(0xFF38BDF8), Color(0xFF10B981)),
}

internal object DjVaultSplashState {
    private var splashCompletedThisLaunch = false

    fun hasCompleted(): Boolean = splashCompletedThisLaunch

    fun markCompleted() {
        splashCompletedThisLaunch = true
    }
}

@Composable
internal fun DjVaultStartupSplash() {
    var visible by remember { mutableStateOf(!DjVaultSplashState.hasCompleted()) }
    val alpha = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    var rotation by remember { mutableFloatStateOf(0f) }

    if (!visible) return

    LaunchedEffect(Unit) {
        var previousFrame = 0L
        while (true) {
            withFrameNanos { frame ->
                if (previousFrame != 0L) {
                    rotation = (rotation + (frame - previousFrame) / 1_000_000_000f * 200f) % 360f
                }
                previousFrame = frame
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(1_400)
        alpha.animateTo(0f, animationSpec = tween(durationMillis = 350))
        DjVaultSplashState.markCompleted()
        visible = false
    }

    fun dismissNow() {
        scope.launch {
            alpha.snapTo(0f)
            DjVaultSplashState.markCompleted()
            visible = false
        }
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { this.alpha = alpha.value }
            .background(Color(0xFF06080D))
            .clickable(onClick = ::dismissNow),
    ) {
        Column(
            Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(Modifier.size(176.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension * 0.39f
                drawCircle(Color(0xFF111925), radius * 1.12f, center)
                drawCircle(Color(0xFF05070B), radius, center)
                for (ring in 1..8) {
                    val grooveRadius = radius * (0.38f + ring * 0.065f)
                    drawCircle(Color(0xFF4B5868).copy(alpha = 0.34f), grooveRadius, center, style = Stroke(1.dp.toPx()))
                }
                drawArc(
                    color = Color(0xFF00E5FF),
                    startAngle = 90f + rotation,
                    sweepAngle = 174f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius * 1.08f, center.y - radius * 1.08f),
                    size = Size(radius * 2.16f, radius * 2.16f),
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color(0xFFFF7043),
                    startAngle = 270f + rotation,
                    sweepAngle = 174f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius * 1.08f, center.y - radius * 1.08f),
                    size = Size(radius * 2.16f, radius * 2.16f),
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round),
                )
                drawCircle(Color(0xFF00E5FF).copy(alpha = 0.16f), radius * 0.23f, center)
                drawCircle(Color(0xFF00E5FF), radius * 0.16f, center, style = Stroke(2.dp.toPx()))
                drawCircle(Color.White, radius * 0.055f, center)
                val armPivot = Offset(center.x + radius * 0.72f, center.y - radius * 0.88f)
                val armJoint = Offset(center.x + radius * 0.43f, center.y - radius * 0.43f)
                val needle = Offset(center.x + radius * 0.24f, center.y - radius * 0.16f)
                drawLine(Color.White, armPivot, armJoint, 4.dp.toPx(), StrokeCap.Round)
                drawLine(Color(0xFF00E5FF), armJoint, needle, 3.dp.toPx(), StrokeCap.Round)
                drawCircle(Color.White, 4.dp.toPx(), armPivot)
            }
            Spacer(Modifier.height(24.dp))
            Text("DJvault", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            Spacer(Modifier.height(6.dp))
            Text("BUILT FOR PARTY LOVERS", color = Color(0xFF9AA8B8), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        }
        Text(
            "Developed by Aftab with ❤️",
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
            color = Color(0xFFEAFBFF),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
internal fun DjVaultAboutDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.widthIn(max = 420.dp).padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF101722),
            contentColor = Color.White,
        ) {
            Column(
                Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("DJvault", fontSize = 28.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
                Text("Developed by Aftab Khan", color = Color(0xFFB9F7FF), fontWeight = FontWeight.SemiBold)
                Text("Built for Party Lovers", color = Color(0xFFD5DCE5))
                Text("Developed by Aftab with ❤️", color = Color(0xFFB9F7FF), fontSize = 13.sp)
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).background(Color(0xFF080D14)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("POWERED BY METROLIST · GPL-3.0", color = Color(0xFF00E5FF), fontSize = 11.sp, fontWeight = FontWeight.Black)
                    Text(
                        "DJvault builds on the Metrolist Project and its contributors for YouTube Music streaming, caching, library functionality, and Media3 playback architecture.",
                        color = Color(0xFFD5DCE5),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "Metrolist Upstream ↗",
                        Modifier.clickable { uriHandler.openUri("https://github.com/mostafaalagamy/Metrolist") }.padding(vertical = 5.dp),
                        color = Color(0xFF00E5FF),
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "DJvault Source ↗",
                        Modifier.clickable { uriHandler.openUri("https://github.com/i-m-zarvis/Metrolist-DJ-") }.padding(vertical = 5.dp),
                        color = Color(0xFF00E5FF),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row(Modifier.align(Alignment.End)) {
                    Text("CLOSE", Modifier.clickable(onClick = onDismiss).padding(horizontal = 14.dp, vertical = 10.dp), color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
