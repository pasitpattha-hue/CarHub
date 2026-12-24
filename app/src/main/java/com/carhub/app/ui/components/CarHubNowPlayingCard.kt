package com.carhub.app.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal val YT_MUSIC_PACKAGES = listOf(
    "com.google.android.apps.youtube.music",
    "app.revanced.android.apps.youtube.music",
    "app.rvx.android.apps.youtube.music",
)

internal val YOUTUBE_PACKAGES = listOf(
    "com.google.android.youtube",
    "app.revanced.android.youtube",
    "app.rvx.android.youtube",
    "com.teamsmart.videomanager.tv",
    "com.liskovsoft.smarttubetv.beta",
)

internal val SPOTIFY_PACKAGES = listOf(
    "com.spotify.music",
)

internal val BRAVE_BROWSER_PACKAGES = listOf(
    "com.brave.browser",
    "com.brave.browser_beta",
    "com.brave.browser_nightly",
)

internal val FALLBACK_BROWSER_PACKAGES = listOf(
    "com.android.chrome",
    "org.mozilla.firefox",
    "com.microsoft.emmx",
    "com.sec.android.app.sbrowser",
    "com.opera.browser",
)

internal fun resolvePreferredBrowserPackage(pm: PackageManager): String? {
    for (pkg in BRAVE_BROWSER_PACKAGES + FALLBACK_BROWSER_PACKAGES) {
        val intent = runCatching {
            pm.getLaunchIntentForPackage(pkg) ?: pm.getLeanbackLaunchIntentForPackage(pkg)
        }.getOrNull()
        if (intent != null) return pkg
    }
    return null
}

internal fun buildPreferredBrowserUrlIntent(pm: PackageManager, url: String): Intent {
    val pkg = resolvePreferredBrowserPackage(pm)
    return Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg != null) setPackage(pkg)
    }
}

fun launchPreferredBrowser(
    context: Context,
    url: String? = null,
    preferAdjacent: Boolean = true,
) {
    val pm = context.packageManager
    if (!url.isNullOrBlank()) {
        val targeted = buildPreferredBrowserUrlIntent(pm, url)
        if (preferAdjacent) {
            val adjOk = runCatching {
                context.startActivity(
                    Intent(targeted).apply {
                        addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.isSuccess
            if (adjOk) return
        }
        val normalOk = runCatching { context.startActivity(targeted) }.isSuccess
        if (normalOk) return

        val fallbackOk = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        }.isSuccess
        if (!fallbackOk) {
            Toast.makeText(context, "ไม่พบแอปเบราว์เซอร์ (แนะนำติดตั้ง Brave)", Toast.LENGTH_SHORT).show()
        }
        return
    }

    val resolvedLaunch = resolveFirstLaunchIntentForPackages(pm, BRAVE_BROWSER_PACKAGES + FALLBACK_BROWSER_PACKAGES)
    if (resolvedLaunch != null) {
        if (preferAdjacent) {
            val adjOk = runCatching {
                context.startActivity(
                    Intent(resolvedLaunch).apply {
                        addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }.isSuccess
            if (adjOk) return
        }
        val normalOk = runCatching {
            context.startActivity(
                Intent(resolvedLaunch).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
        }.isSuccess
        if (normalOk) return
    }

    val selectorOk = runCatching {
        context.startActivity(
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }.isSuccess
    if (selectorOk) return

    val webOk = runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://search.brave.com")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }.isSuccess
    if (!webOk) {
        Toast.makeText(context, "ไม่พบแอปเบราว์เซอร์ (แนะนำติดตั้ง Brave)", Toast.LENGTH_SHORT).show()
    }
}

internal fun resolveFirstLaunchIntentForPackages(
    pm: PackageManager,
    packages: List<String>,
): Intent? {
    for (pkg in packages) {
        val intent = runCatching {
            pm.getLaunchIntentForPackage(pkg) ?: pm.getLeanbackLaunchIntentForPackage(pkg)
        }.getOrNull()
        if (intent != null) return intent
    }
    return null
}

/**
 * Android Auto Coolwalk-style media controller widget for bottom-left of the RHD cockpit.
 * Controls system media playback & stream volume directly via AudioManager without needing
 * notification listener permissions.
 */
@Composable
fun CarHubNowPlayingCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val audioManager = remember(context) {
        context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    var isMusicActive by remember { mutableStateOf(audioManager?.isMusicActive == true) }
    var currentVol by remember {
        mutableIntStateOf(audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0)
    }
    var maxVol by remember {
        mutableIntStateOf((audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1))
    }

    LaunchedEffect(audioManager) {
        if (audioManager == null) return@LaunchedEffect
        while (true) {
            isMusicActive = audioManager.isMusicActive
            currentVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            delay(1000L)
        }
    }

    fun sendMediaKey(keyCode: Int) {
        val mgr = audioManager ?: return
        runCatching {
            mgr.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            mgr.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        isMusicActive = mgr.isMusicActive
    }

    fun adjustVolume(direction: Int) {
        val mgr = audioManager ?: return
        runCatching {
            mgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            currentVol = mgr.getStreamVolume(AudioManager.STREAM_MUSIC)
        }
    }

    fun launchSpecificMediaApp(
        packages: List<String>,
        fallbackWebUrl: String,
        appLabel: String,
    ) {
        val pm = context.packageManager
        val resolvedIntent = resolveFirstLaunchIntentForPackages(pm, packages)
        if (resolvedIntent != null) {
            val adjacentOk = runCatching {
                val adjIntent = Intent(resolvedIntent).apply {
                    addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(adjIntent)
            }.isSuccess
            if (adjacentOk) return

            val normalOk = runCatching {
                val plainIntent = Intent(resolvedIntent).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(plainIntent)
            }.isSuccess
            if (normalOk) return
        }

        launchPreferredBrowser(context, url = fallbackWebUrl)
    }

    fun launchDefaultMusicSelector() {
        val intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            Toast.makeText(context, "ไม่พบแอปเล่นเพลงในเครื่อง", Toast.LENGTH_SHORT).show()
        }
    }

    val volPct = ((currentVol.toFloat() / maxVol.toFloat()) * 100f).toInt().coerceIn(0, 100)

    Card(
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 180.dp || maxWidth < 350.dp
            if (compact) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = if (isMusicActive) {
                                            listOf(Color(0xFF059669), Color(0xFF0284C7))
                                        } else {
                                            listOf(Color(0xFF1E293B), Color(0xFF334155))
                                        }
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isMusicActive) "เล่นอยู่" else "เพลง",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(999.dp),
                                onClick = { launchPreferredBrowser(context) },
                            ) {
                                Text(
                                    text = "🌐 Brave",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = RoundedCornerShape(999.dp),
                                onClick = {
                                    launchSpecificMediaApp(
                                        packages = YT_MUSIC_PACKAGES,
                                        fallbackWebUrl = "https://music.youtube.com",
                                        appLabel = "YouTube Music",
                                    )
                                },
                            ) {
                                Text(
                                    text = "▶ YT Music",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(999.dp),
                                onClick = {
                                    launchSpecificMediaApp(
                                        packages = YOUTUBE_PACKAGES,
                                        fallbackWebUrl = "https://m.youtube.com",
                                        appLabel = "YouTube",
                                    )
                                },
                            ) {
                                Text(
                                    text = "▶ YouTube",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilledTonalIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = "เพลงก่อนหน้า", modifier = Modifier.size(20.dp))
                            }
                            FilledIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.size(42.dp),
                            ) {
                                Icon(
                                    imageVector = if (isMusicActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "เล่น / หยุดชั่วคราว",
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                            FilledTonalIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) },
                                modifier = Modifier.size(38.dp),
                            ) {
                                Icon(Icons.Default.SkipNext, contentDescription = "เพลงถัดไป", modifier = Modifier.size(20.dp))
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { adjustVolume(AudioManager.ADJUST_LOWER) },
                                contentPadding = PaddingValues(0.dp),
                                shape = CircleShape,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "ลดเสียง", modifier = Modifier.size(18.dp))
                            }
                            Text(
                                text = "$volPct%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                            FilledTonalButton(
                                onClick = { adjustVolume(AudioManager.ADJUST_RAISE) },
                                contentPadding = PaddingValues(0.dp),
                                shape = CircleShape,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "เพิ่มเสียง", modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { launchPreferredBrowser(context) },
                            label = { Text("🌐 Brave", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = YT_MUSIC_PACKAGES,
                                    fallbackWebUrl = "https://music.youtube.com",
                                    appLabel = "YouTube Music",
                                )
                            },
                            label = { Text("▶ YT Music", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = YOUTUBE_PACKAGES,
                                    fallbackWebUrl = "https://m.youtube.com",
                                    appLabel = "YouTube",
                                )
                            },
                            label = { Text("▶ YouTube", fontSize = 11.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = SPOTIFY_PACKAGES,
                                    fallbackWebUrl = "https://open.spotify.com",
                                    appLabel = "Spotify",
                                )
                            },
                            label = { Text("Spotify", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = { launchDefaultMusicSelector() },
                            label = { Text("แอปเพลง", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 32.dp),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(14.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Header + Artwork + Status
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = if (isMusicActive) {
                                            listOf(Color(0xFF059669), Color(0xFF0284C7))
                                        } else {
                                            listOf(Color(0xFF1E293B), Color(0xFF334155))
                                        }
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(28.dp),
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isMusicActive) "กำลังเล่นเพลง (Now Playing)" else "เครื่องเล่นเพลง (Now Playing)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (isMusicActive) "กำลังออกเสียงผ่านเครื่องเสียงรถ" else "กด Play หรือเลือกแอปเพลงด้านล่าง",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isMusicActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Surface(
                            color = if (isMusicActive) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(999.dp),
                        ) {
                            Text(
                                text = if (isMusicActive) "PLAYING" else "IDLE",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isMusicActive) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    // Transport Controls + Volume Strip
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) },
                                modifier = Modifier.size(50.dp),
                            ) {
                                Icon(Icons.Default.SkipPrevious, contentDescription = "เพลงก่อนหน้า", modifier = Modifier.size(26.dp))
                            }

                            FilledIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier.size(56.dp),
                            ) {
                                Icon(
                                    imageVector = if (isMusicActive) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = "เล่น / หยุดชั่วคราว",
                                    modifier = Modifier.size(30.dp),
                                )
                            }

                            FilledTonalIconButton(
                                onClick = { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) },
                                modifier = Modifier.size(50.dp),
                            ) {
                                Icon(Icons.Default.SkipNext, contentDescription = "เพลงถัดไป", modifier = Modifier.size(26.dp))
                            }
                        }

                        // Volume Control Cluster
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).padding(start = 12.dp),
                        ) {
                            FilledTonalButton(
                                onClick = { adjustVolume(AudioManager.ADJUST_LOWER) },
                                contentPadding = PaddingValues(0.dp),
                                shape = CircleShape,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeDown, contentDescription = "ลดเสียง", modifier = Modifier.size(20.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "เสียง $volPct%",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                LinearProgressIndicator(
                                    progress = { (currentVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                )
                            }
                            FilledTonalButton(
                                onClick = { adjustVolume(AudioManager.ADJUST_RAISE) },
                                contentPadding = PaddingValues(0.dp),
                                shape = CircleShape,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "เพิ่มเสียง", modifier = Modifier.size(20.dp))
                            }
                        }
                    }

                    // Music App Quick-Launch Chips
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { launchPreferredBrowser(context) },
                            label = { Text("🌐 Brave", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 38.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = YT_MUSIC_PACKAGES,
                                    fallbackWebUrl = "https://music.youtube.com",
                                    appLabel = "YouTube Music",
                                )
                            },
                            label = { Text("▶ YT Music", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 38.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = YOUTUBE_PACKAGES,
                                    fallbackWebUrl = "https://m.youtube.com",
                                    appLabel = "YouTube",
                                )
                            },
                            label = { Text("▶ YouTube", fontSize = 12.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.heightIn(min = 38.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = {
                                launchSpecificMediaApp(
                                    packages = SPOTIFY_PACKAGES,
                                    fallbackWebUrl = "https://open.spotify.com",
                                    appLabel = "Spotify",
                                )
                            },
                            label = { Text("Spotify", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 38.dp),
                        )
                        FilterChip(
                            selected = false,
                            onClick = { launchDefaultMusicSelector() },
                            label = { Text("แอปเพลงในเครื่อง", fontSize = 12.sp, fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.heightIn(min = 38.dp),
                        )
                    }
                }
            }
        }
    }
}
