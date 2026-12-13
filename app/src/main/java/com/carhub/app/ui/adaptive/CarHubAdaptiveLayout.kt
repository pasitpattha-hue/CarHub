package com.carhub.app.ui.adaptive

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import com.carhub.app.service.HeadUnitDisplayMode
import com.carhub.app.service.HeadUnitRailSide

enum class CarHubLayoutClass {
    HEAD_UNIT_WIDE,
    HEAD_UNIT_SPLIT,
    PHONE_PORTRAIT,
}

data class CarHubWindowSpec(
    val layoutClass: CarHubLayoutClass,
    val widthDp: Int,
    val heightDp: Int,
    val isAutomotiveSizing: Boolean,
    val isTwoPane: Boolean,
    val useSideRail: Boolean,
    val railSide: HeadUnitRailSide,
    val rightOverlaySafePaddingDp: Int,
    val minTouchHeightDp: Int,
)

/**
 * Resolves the responsive layout profile for:
 * - Full-screen aftermarket Android head units like ALPHA FINNIX (2000x1200 across 240/280/320/400 dpi)
 * - 50/50 split-screen side-by-side with Google Maps (~1000x1200 px -> ~500x600 dp)
 * - Standard portrait smartphones
 */
fun resolveCarHubWindowSpec(
    widthDp: Int,
    heightDp: Int,
    isCarUiMode: Boolean = false,
    displayMode: HeadUnitDisplayMode = HeadUnitDisplayMode.AUTO,
    railSide: HeadUnitRailSide = HeadUnitRailSide.RIGHT,
    avoidRightOverlays: Boolean = true,
): CarHubWindowSpec {
    val safeW = widthDp.coerceAtLeast(320)
    val safeH = heightDp.coerceAtLeast(320)
    val aspect = safeW.toFloat() / safeH.toFloat()

    val layoutClass = when (displayMode) {
        HeadUnitDisplayMode.PHONE -> CarHubLayoutClass.PHONE_PORTRAIT
        HeadUnitDisplayMode.HEAD_UNIT -> {
            if (safeW >= 580) CarHubLayoutClass.HEAD_UNIT_WIDE else CarHubLayoutClass.HEAD_UNIT_SPLIT
        }
        HeadUnitDisplayMode.AUTO -> {
            val isWideLandscape = (safeW >= 720 && safeW > safeH) ||
                (safeW >= 600 && safeW >= (safeH * 1.25f).toInt()) ||
                (isCarUiMode && safeW >= 580)

            val isSplitHeadUnit = !isWideLandscape && (
                isCarUiMode ||
                    (safeW in 480..719 && safeH >= 520 && aspect in 0.70f..1.25f)
                )

            when {
                isWideLandscape -> CarHubLayoutClass.HEAD_UNIT_WIDE
                isSplitHeadUnit -> CarHubLayoutClass.HEAD_UNIT_SPLIT
                else -> CarHubLayoutClass.PHONE_PORTRAIT
            }
        }
    }

    val isAutomotiveSizing = layoutClass != CarHubLayoutClass.PHONE_PORTRAIT
    val useSideRail = layoutClass == CarHubLayoutClass.HEAD_UNIT_WIDE
    val isTwoPane = layoutClass == CarHubLayoutClass.HEAD_UNIT_WIDE
    val rightOverlayPad = if (useSideRail && avoidRightOverlays) 28 else 0
    val minTouch = if (isAutomotiveSizing) 56 else 48

    return CarHubWindowSpec(
        layoutClass = layoutClass,
        widthDp = safeW,
        heightDp = safeH,
        isAutomotiveSizing = isAutomotiveSizing,
        isTwoPane = isTwoPane,
        useSideRail = useSideRail,
        railSide = railSide,
        rightOverlaySafePaddingDp = rightOverlayPad,
        minTouchHeightDp = minTouch,
    )
}

@Composable
fun rememberCarHubWindowSpec(
    displayMode: HeadUnitDisplayMode,
    railSide: HeadUnitRailSide,
    avoidRightOverlays: Boolean,
): CarHubWindowSpec {
    val config = LocalConfiguration.current
    val isCarUiMode = (config.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_CAR
    return remember(
        config.screenWidthDp,
        config.screenHeightDp,
        isCarUiMode,
        displayMode,
        railSide,
        avoidRightOverlays,
    ) {
        resolveCarHubWindowSpec(
            widthDp = config.screenWidthDp,
            heightDp = config.screenHeightDp,
            isCarUiMode = isCarUiMode,
            displayMode = displayMode,
            railSide = railSide,
            avoidRightOverlays = avoidRightOverlays,
        )
    }
}
