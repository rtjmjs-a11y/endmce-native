package com.endmce.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.endmce.app.AppState
import kotlinx.coroutines.delay

@Composable
fun EndmceRoot(state: AppState) {
    BackHandler(
        enabled = state.screen == "editor" || state.screen == "media" ||
            state.screen == "dex" || state.screen == "web"
    ) {
        when (state.screen) {
            "media" -> state.leaveMedia()
            "dex" -> state.leaveDex()
            "web" -> if (!BrowserHub.handleBack()) state.leaveBrowser()
            else -> state.screen = "browser"
        }
    }
    Box(Modifier.fillMaxSize()) {
        // Animated astrolabe star field — the lowest layer of the whole app;
        // every screen paints translucent scrims on top of it.
        // The file manager draws its own centred plate (FileManagerBackground.kt),
        // so the shared one is skipped there to avoid two backgrounds at once.
        if (state.screen != "browser" && state.screen != "imageEdit" && state.screen != "web") {
            AppBackgroundLayer(Modifier.fillMaxSize()) { m -> AstrolabeBackground(m) }
        }
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            AnimatedContent(
                targetState = state.screen,
                transitionSpec = {
                    if (targetState == "editor" || targetState == "media" ||
                        targetState == "dex" || targetState == "imageEdit" ||
                        targetState == "web"
                    ) {
                        (slideInHorizontally(tween(380, easing = FastOutSlowInEasing)) { it / 3 } +
                            fadeIn(tween(300, easing = FastOutSlowInEasing))) togetherWith
                            (slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { -it / 5 } +
                                fadeOut(tween(220)))
                    } else {
                        (slideInHorizontally(tween(360, easing = FastOutSlowInEasing)) { -it / 3 } +
                            fadeIn(tween(280, easing = FastOutSlowInEasing))) togetherWith
                            (slideOutHorizontally(tween(320, easing = FastOutSlowInEasing)) { it / 3 } +
                                fadeOut(tween(220)))
                    }
                },
                label = "screenTransition",
            ) { screen ->
                when (screen) {
                    "editor" -> EditorScreen(state)
                    "media" -> MediaScreen(state)
                    "dex" -> DexViewerScreen(state)
                    "web" -> BrowserScreen(state)
                    // 轻量图片编辑器自带返回拦截（未保存确认），root 的 BackHandler 不接管 imageEdit。
                    "imageEdit" -> LightImageEditorScreen(state)
                    else -> FileBrowserScreen(state)
                }
            }
        }
        val msg = state.message
        var lastMsg by remember { mutableStateOf<String?>(null) }
        if (msg != null) lastMsg = msg
        LaunchedEffect(msg) {
            if (msg != null) {
                delay(2200)
                if (state.message == msg) state.message = null
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = msg != null,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 } +
                scaleIn(tween(220), initialScale = 0.94f),
            exit = fadeOut(tween(150)) + slideOutVertically(tween(160)) { it / 4 } +
                scaleOut(tween(160), targetScale = 0.96f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 64.dp),
        ) {
            Row(
                modifier = Modifier
                    // 悬浮提示条：与子菜单同款外部柔和投影（写 clip 之前；外层已留 16/64dp 空隙）。
                    .softBottomShadow(ShapeLarge, elevation = 16.dp, strong = true)
                    .clip(ShapeLarge)
                    .background(Palette.PanelHi)
                    .border(1.dp, Palette.Line, ShapeLarge)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(Palette.Accent))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = msg ?: lastMsg.orEmpty(),
                    color = Palette.TextHi,
                    fontSize = 12.5.sp,
                )
            }
        }
    }
    LaunchedEffect(state.allFilesGranted) {
        if (state.allFilesGranted && state.allFilesGuideDialog) state.allFilesGuideDialog = false
    }
    if (state.allFilesGuideDialog && !state.allFilesGranted) {
        Android17PermissionGuideDialog(state, onDismiss = { state.allFilesGuideDialog = false })
    }
    if (state.privilegedDialog) {
        PrivilegedAccessDialog(state, onDismiss = { state.privilegedDialog = false })
    }
}
