package com.muerzhi.app

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BypassManagerSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var autoBypassEnabled by remember { mutableStateOf(BypassRuleStore.isAutoBypassEnabled(context)) }
    var manualDomains by remember { mutableStateOf(BypassRuleStore.getManualDomains(context)) }
    var autoDomains by remember { mutableStateOf(NativeBridge.getAutoBypassDomains()) }
    var domainInput by remember { mutableStateOf("") }

    fun refreshLists() {
        BypassRuleStore.syncToNative(context)
        manualDomains = BypassRuleStore.getManualDomains(context)
        autoDomains = NativeBridge.getAutoBypassDomains()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFAFFFDF9),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = null,
                    tint = MuerzhiColors.LogoAmberDeep,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "防断网旁路规则",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MuerzhiColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "未 Root 手机遇到不信任用户证书或证书锁定的 App 时，开启自动旁路会在首次握手被拒后自动将该域名切为直通透传，防止软件报「网络错误」，同时保留其余 HTTP/CDN 抓包。",
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = MuerzhiColors.TextSecondary
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFFFFF8EB),
                border = BorderStroke(1.dp, MuerzhiColors.LogoCream),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "TLS 握手失败自动旁路",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MuerzhiColors.TextPrimary
                        )
                        Text(
                            text = if (autoBypassEnabled) "已开启 · 证书被拒后自动直通放行" else "已关闭 · 严格尝试解密",
                            fontSize = 11.sp,
                            color = MuerzhiColors.TextSecondary
                        )
                    }
                    Switch(
                        checked = autoBypassEnabled,
                        onCheckedChange = { enabled ->
                            autoBypassEnabled = enabled
                            BypassRuleStore.setAutoBypassEnabled(context, enabled)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = MuerzhiColors.LogoAmber
                        )
                    )
                }
            }

            // Auto-learned domains section
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "本次自动识别的旁路域名 (${autoDomains.size})",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MuerzhiColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (autoDomains.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            NativeBridge.clearAutoBypassDomains()
                            refreshLists()
                            Toast.makeText(context, "已清空自动旁路列表", Toast.LENGTH_SHORT).show()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("全部重试", fontSize = 12.sp, color = MuerzhiColors.LogoAmberDeep)
                    }
                }
            }

            if (autoDomains.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFDF7EC),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "暂无自动旁路域名。当某软件拒绝抓包证书时，对应域名会自动出现在这里。",
                        fontSize = 12.sp,
                        color = MuerzhiColors.TextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    autoDomains.forEach { domain ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFFFFF8EB),
                            border = BorderStroke(1.dp, MuerzhiColors.LogoCream),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = domain,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MuerzhiColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(MuerzhiColors.LogoAmber.copy(alpha = 0.16f))
                                        .clickable {
                                            BypassRuleStore.addManualDomain(context, domain)
                                            NativeBridge.removeAutoBypassDomain(domain)
                                            refreshLists()
                                            Toast.makeText(context, "已固定旁路 $domain", Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text(
                                        text = "固定",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MuerzhiColors.LogoAmberDeep
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "移出旁路",
                                    tint = MuerzhiColors.TextSecondary,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable {
                                            NativeBridge.removeAutoBypassDomain(domain)
                                            refreshLists()
                                        }
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MuerzhiColors.LogoCream)

            // Manual persistent bypass rules
            Text(
                text = "永久手动旁路域名 (${manualDomains.size})",
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MuerzhiColors.TextPrimary
            )
            Text(
                text = "填入主域名即可匹配其及所有子域名（如填入 example.com 会同时放行 api.example.com）。",
                fontSize = 11.sp,
                color = MuerzhiColors.TextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(Color(0xFFFFF8EB))
                        .border(1.dp, MuerzhiColors.LogoCream, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    if (domainInput.isEmpty()) {
                        Text(
                            text = "输入域名或链接，如 api.example.com",
                            fontSize = 12.sp,
                            color = MuerzhiColors.TextSecondary
                        )
                    }
                    BasicTextField(
                        value = domainInput,
                        onValueChange = { domainInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = MuerzhiColors.TextPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(MuerzhiColors.LogoAmberDeep),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Button(
                    onClick = {
                        val added = BypassRuleStore.addManualDomain(context, domainInput)
                        if (added != null) {
                            domainInput = ""
                            refreshLists()
                            Toast.makeText(context, "已添加旁路：$added", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "请输入有效的域名", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = MuerzhiColors.LogoAmber),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (manualDomains.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(0xFFFDF7EC),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "暂无手动旁路规则。也可以点开任意抓包记录，点击「旁路此域名」快捷添加。",
                        fontSize = 12.sp,
                        color = MuerzhiColors.TextSecondary,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    manualDomains.forEach { domain ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, MuerzhiColors.LogoCream),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = domain,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MuerzhiColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除规则",
                                    tint = MuerzhiColors.StatusError,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable {
                                            BypassRuleStore.removeManualDomain(context, domain)
                                            refreshLists()
                                        }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
