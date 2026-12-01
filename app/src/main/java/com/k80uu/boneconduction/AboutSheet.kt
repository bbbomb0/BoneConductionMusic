package com.k80uu.boneconduction

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.ImageView
import android.widget.Toast
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import kotlinx.serialization.Serializable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.transition.navGraphicsTransition
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

private const val PROJECT_URL = "https://github.com/bbbomb0/SoundEngine"
private const val ISSUES_URL = "$PROJECT_URL/issues"
private const val MUIX_URL = "https://github.com/compose-miuix-ui/miuix"
private const val A2HHOOK_URL = "https://github.com/bbbomb0/A2HHook"
private const val AUTHOR_URL = "https://www.coolapk.com/u/21330825"
private const val SUPPORTER_URL = "https://www.coolapk.com/u/12028269"
private const val CONTRIBUTOR_URL = "https://www.coolapk.com/u/8369382"
private const val GROUP_URL = "mqqapi://card/show_pslcard?src_type=internal&version=1&uin=778505328&card_type=group&source=qrcode"
private val paymentNames = listOf("微信支付", "微信赞赏", "支付宝")
private val paymentIcons = listOf(R.drawable.payment_wechat_pay, R.drawable.payment_wechat_reward, R.drawable.payment_alipay)
private val paymentCodes = listOf(R.drawable.donate_wechat_pay, R.drawable.donate_wechat, R.drawable.donate_alipay)

@Serializable
private sealed interface AboutPage : NavKey {
    @Serializable data object Overview : AboutPage
    @Serializable data object Engine : AboutPage
    @Serializable data object History : AboutPage
    @Serializable data object Licenses : AboutPage
    @Serializable data object Support : AboutPage
    @Serializable data class Payment(val index: Int) : AboutPage
}

/** Miuix about sheet: native sheet gestures + spring page transitions + nested back stack. */
@Composable
internal fun AboutBottomSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val pageStack = rememberNavBackStack<AboutPage>(AboutPage.Overview)
    val page = pageStack.last()
    val title = when (page) {
        AboutPage.Engine -> "引擎与路由"
        AboutPage.History -> "版本记录"
        AboutPage.Licenses -> "开源与许可"
        AboutPage.Support -> "请作者喝杯咖啡"
        is AboutPage.Payment -> paymentNames[page.index]
        else -> "关于"
    }
    val heightLimit = with(LocalDensity.current) {
        (LocalWindowInfo.current.containerSize.height * 0.76f).toDp()
    }

    LaunchedEffect(show) {
        if (show) {
            while (pageStack.size > 1) pageStack.removeLastOrNull()
        }
    }

    fun openPage(destination: AboutPage) {
        if (pageStack.lastOrNull() != destination) {
            pageStack.add(destination)
        }
    }

    fun goBack() {
        if (pageStack.size > 1) {
            pageStack.removeAt(pageStack.lastIndex)
        } else {
            onDismissRequest()
        }
    }

    // Continuous depth keeps push, pop and system-back gestures on one animation.
    val pageTransition = remember {
        navGraphicsTransition(opaqueDepth = 2f) { scope ->
            val depth = scope.relativeDepth
            if (depth <= 0f) {
                translationY = (-depth).coerceIn(0f, 1f) * scope.layoutSize.height
            } else {
                val covered = depth.coerceIn(0f, 1f)
                scaleX = 1f - 0.04f * covered
                scaleY = scaleX
                translationY = -12.dp.toPx() * covered
                alpha = 1f - 0.08f * covered
            }
        }
    }

    OverlayBottomSheet(
        show = show,
        title = title,
        backgroundColor = MiuixTheme.colorScheme.surface,
        startAction = {
            IconButton(onClick = ::goBack, modifier = Modifier.size(44.dp)) {
                Icon(
                    painter = painterResource(
                        if (pageStack.size == 1) R.drawable.ic_close else R.drawable.ic_back,
                    ),
                    contentDescription = if (pageStack.size == 1) "关闭关于" else "返回",
                    tint = MiuixTheme.colorScheme.onSurface,
                )
            }
        },
        onDismissRequest = onDismissRequest,
    ) {
        NavDisplay(
            backStack = pageStack,
            onBack = { if (pageStack.size > 1) pageStack.removeLastOrNull() else onDismissRequest() },
            transition = pageTransition,
            effects = NavDisplayEffects.None,
            modifier = Modifier.height(heightLimit).fillMaxWidth().padding(top = 8.dp),
        ) {
            entry<AboutPage.Overview> {
                AboutOverview(
                    onOpenPage = ::openPage,
                    onOpenLink = { openExternalLink(context, it) },
                )
            }
            entry<AboutPage.Engine> { EngineDetails() }
            entry<AboutPage.History> { VersionHistory() }
            entry<AboutPage.Licenses> {
                LicenseDetails(onOpenLink = { openExternalLink(context, it) })
            }
            entry<AboutPage.Support>(swipeDismiss = NavSwipeDirection.TopToBottom) {
                SupportOptions(onOpenPage = ::openPage)
            }
            entry<AboutPage.Payment>(swipeDismiss = NavSwipeDirection.TopToBottom) { route ->
                PaymentCode(route.index)
            }
        }
    }
}

@Composable
private fun AboutOverview(
    onOpenPage: (AboutPage) -> Unit,
    onOpenLink: (String) -> Unit,
) {
    val context = LocalContext.current
    val packageInfo = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0) }
    val version = packageInfo.versionName ?: "1.3.0"
    val versionCode = packageInfo.longVersionCode

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    AndroidView(
                        factory = { viewContext ->
                            ImageView(viewContext).apply {
                                setImageResource(R.mipmap.ic_launcher)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                contentDescription = "声动引擎应用图标"
                            }
                        },
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(22.dp)),
                    )
                    Text(
                        text = "声动引擎",
                        style = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.SemiBold),
                        color = MiuixTheme.colorScheme.onSurfaceContainer,
                    )
                    Text(
                        text = "把世界调为静音，聆听赛博马达的声音",
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "v$version  ·  $versionCode",
                        style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                        color = MiuixTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.primaryContainer)
                            .padding(horizontal = 13.dp, vertical = 6.dp),
                    )
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AboutActionCard(
                    title = "项目地址",
                    iconRes = R.drawable.ic_github,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenLink(PROJECT_URL) },
                )
                AboutActionCard(
                    title = "交流 QQ 群",
                    iconRes = R.drawable.ic_qq,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenLink(GROUP_URL) },
                )
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(
                    color = MiuixTheme.colorScheme.primary,
                    contentColor = MiuixTheme.colorScheme.onPrimary,
                ),
                onClick = { onOpenPage(AboutPage.Support) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_heart),
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "赞赏支持",
                        color = MiuixTheme.colorScheme.onPrimary,
                        style = MiuixTheme.textStyles.button,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                BasicComponent(
                    title = "作者",
                    summary = "酷安 @bb_bomb",
                    startAction = {
                        Image(
                            painter = painterResource(R.drawable.coolapk),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 14.dp).size(26.dp),
                        )
                    },
                    endActions = {
                        Text(
                            text = "© 2026",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    onClick = { onOpenLink(AUTHOR_URL) },
                )
                ArrowPreference(
                    title = "支持者 · 凡a心",
                    summary = "感谢支持 · 点击在酷安中查看主页",
                    startAction = {
                        Image(
                            painter = painterResource(R.drawable.coolapk),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 14.dp).size(26.dp),
                        )
                    },
                    onClick = { onOpenLink(SUPPORTER_URL) },
                )
                ArrowPreference(
                    title = "代码贡献者 · 本地主机",
                    summary = "人声清晰 · PR #2 · 点击查看酷安主页",
                    startAction = {
                        Image(
                            painter = painterResource(R.drawable.coolapk),
                            contentDescription = null,
                            modifier = Modifier.padding(end = 14.dp).size(26.dp),
                        )
                    },
                    onClick = { onOpenLink(CONTRIBUTOR_URL) },
                )
                ArrowPreference(
                    title = "反馈问题",
                    summary = "提交复现步骤与应用状态",
                    onClick = { onOpenLink(ISSUES_URL) },
                )
                ArrowPreference(
                    title = "引擎与路由",
                    summary = "系统音频、0916C PCM 与 A2H 的边界",
                    onClick = { onOpenPage(AboutPage.Engine) },
                )
                ArrowPreference(
                    title = "版本记录",
                    summary = "1.3.0 更新与历史版本",
                    onClick = { onOpenPage(AboutPage.History) },
                )
                ArrowPreference(
                    title = "开源与许可",
                    summary = "项目许可、组件来源与致谢",
                    onClick = { onOpenPage(AboutPage.Licenses) },
                )
            }
        }

        item {
            Text(
                text = "为 REDMI K80 Ultra（dali / 25060RK16C）上的 0916C PCM 直通研究而构建",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun SupportOptions(onOpenPage: (AboutPage) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                paymentNames.forEachIndexed { index, name ->
                    ArrowPreference(
                        title = name,
                        startAction = {
                            Image(
                                painter = painterResource(paymentIcons[index]),
                                contentDescription = null,
                                modifier = Modifier.padding(end = 12.dp).size(34.dp),
                            )
                        },
                        onClick = { onOpenPage(AboutPage.Payment(index)) },
                    )
                }
                Text(
                    text = "感谢每一份支持 · 所有收款码均为本地离线图片",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun PaymentCode(index: Int) {
    Column(
        modifier = Modifier.fillMaxSize()
            .background(MiuixTheme.colorScheme.surface).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Image(
                painter = painterResource(paymentCodes[index]),
                contentDescription = "${paymentNames[index]}支持码",
                modifier = Modifier.fillMaxSize().padding(16.dp),
            )
        }
        Text(
            text = "打开对应 App 扫码即可 · 完全自愿支持",
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun AboutActionCard(
    title: String,
    iconRes: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        modifier = modifier,
        cornerRadius = 16.dp,
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 15.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceContainer,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.button.copy(fontWeight = FontWeight.SemiBold),
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                )
            }
        }
    }
}

@Composable
private fun EngineDetails() {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AboutInfoCard(
                kicker = "01  ·  输入",
                title = "把正在播放的音频送入 PCM",
                body = "系统音频通过 Android MediaProjection / AudioPlaybackCapture 获取；麦克风通过录音权限输入；抖音在 K80U 上经系统授权捕获后观察到非零 PCM 输入；源应用仍须允许捕获；DRM、禁止录音策略或系统限制可能导致无输入",
            )
        }
        item {
            AboutInfoCard(
                kicker = "02  ·  输出",
                title = "0916C 原始 PCM 直通",
                body = "K80U 使用 CS40L26 的 PCM 路由，不将歌曲压成 VibrationEffect 波形；PCM 增益按用户设置写入；新设备默认 35%，升级保留用户已保存值；媒体音量控制扬声器，不决定 PCM 是否送入马达",
            )
        }
        item {
            AboutInfoCard(
                kicker = "03  ·  路由边界",
                title = "PCM 与 A2H 不能同时选",
                body = "CS40L26 输出源为 PCM 或 A2H 二选一；本应用的歌曲直通使用 PCM；A2HHook 白名单仅对单独启用的原厂 A2H 路径生效，不是 PCM 的前置条件；切换前先停止当前引擎，避免把两条互斥路由混为一谈",
            )
        }
        item {
            AboutInfoCard(
                kicker = "04  ·  适配",
                title = "按机型识别，不猜路由",
                body = "K80 Ultra 的公开/实机标识为 dali、型号 25060RK16C；只有命中目标机型时才启用本机 0916C 直通；其他 Android 设备使用系统可用的兼容触觉能力；遇到未知或冲突状态时应停止并报告，不盲写 mixer",
            )
        }
    }
}

@Composable
private fun VersionHistory() {
    val entries = listOf(
        "1.3.0 · 2026-12-01" to "真实 32 频带频谱与处理模式、人声清晰；音频同步与九档缓冲可调，默认 128×4；整理 Miuix 主题、页面动效与界面触感；改善连续切歌后的延迟追赶；加入 dali 停止协议验证，修复重复停止的释放误报",
        "1.2.6 · 2026-12-01" to "完善 PCM 路由所有权、异常退出回收与停止确认；已验证的 dali ROM 通过原厂 STOP 消息与 ACK 交还 A2H 策略",
        "1.2.5" to "0916C PCM 直通、66% 起的增益安全确认、无 Shizuku 引擎，以及原生 Miuix 控件和完整关于页",
        "1.1.0" to "建立 Android 音频 / 麦克风采集和 Miuix 设置界面，验证设备触觉兼容路径",
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(entries) { (version, summary) ->
            AboutInfoCard(kicker = version, title = summary, body = null)
        }
    }
}

@Composable
private fun LicenseDetails(onOpenLink: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            AboutInfoCard(
                kicker = "开源许可",
                title = "原创工程采用 GNU GPL v3.0",
                body = "第三方库与预编译组件仍适用各自的许可证和版权声明；发布或再打包前请阅读仓库 LICENSE、NOTICE 与 THIRD_PARTY_NOTICES.md",
            )
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = "项目源码与 README",
                    summary = "安装、构建、隐私与已知限制",
                    onClick = { onOpenLink(PROJECT_URL) },
                )
                ArrowPreference(
                    title = "Miuix",
                    summary = "Compose 的 HyperOS 风格 UI 组件库 · Apache-2.0",
                    onClick = { onOpenLink(MUIX_URL) },
                )
                ArrowPreference(
                    title = "A2HHook",
                    summary = "独立的原厂 A2H 路由研究项目",
                    onClick = { onOpenLink(A2HHOOK_URL) },
                )
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
                ArrowPreference(
                    title = "原设计作者",
                    summary = "酷安用户 20321986 · 经授权保留原设计及兼容组件",
                    onClick = { onOpenLink("https://www.coolapk.com/u/20321986") },
                )
            }
        }
        item {
            Text(
                text = "关于页的分组、弹层与子页交互参考 A2HHook Lite；组件与色彩使用本项目依赖的 Miuix 语义体系",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun AboutInfoCard(
    kicker: String,
    title: String,
    body: String?,
) {
    Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(
                text = kicker,
                style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
                color = MiuixTheme.colorScheme.primary,
            )
            Text(
                text = title,
                style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
                color = MiuixTheme.colorScheme.onSurfaceContainer,
            )
            if (body != null) {
                Text(
                    text = body,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

private fun openExternalLink(context: Context, url: String) {
    val uri = url.toUri()
    if (uri.host?.endsWith("coolapk.com") == true) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage("com.coolapk.market"))
            return
        } catch (_: ActivityNotFoundException) {
            // Keep the public profile usable on devices without the CoolAPK app.
        }
    }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "未找到可以打开链接的应用", Toast.LENGTH_SHORT).show()
    }
}
