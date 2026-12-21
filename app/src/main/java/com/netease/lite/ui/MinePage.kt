// 「我的」页 —— 微信「我」那味儿：灰底 + 白块分组 + 一行一个入口。
//
// 1.3.x 起底部最后一格从「设置」改成「我的」：微信把设置收进「我」里，
// 这里照做 —— 用户头像块在最上，下面两组白块：我的音乐（喜欢 / 最近 / 下载 /
// 云盘 / 队列）和设置入口。设置页本身在 ui/Pages.kt 里另外改成微信设置列表。

package com.netease.lite.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netease.lite.AppViewModel
import com.netease.lite.Route
import com.netease.lite.ui.glass.LocalGlassBarInset

@Composable
fun MinePage(vm: AppViewModel) {
    val s = skin
    Column(
        Modifier
            .fillMaxSize()
            .background(s.bg1)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp + LocalGlassBarInset.current),
    ) {
        Spacer(Modifier.height(8.dp))

        // 用户块：头像 + 昵称 + 签名。点进个人主页（未登录去登录）。
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(s.bg2)
                .clickable {
                    val id = vm.me?.id
                    if (id != null && id > 0) {
                        vm.go(Route.User(id, vm.me?.nickname ?: "我"))
                    } else {
                        vm.go(Route.Startup)
                    }
                }
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(vm.me?.avatar, 64.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        vm.me?.nickname ?: "未登录",
                        color = s.text0,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if ((vm.me?.vipType ?: 0) > 0) VipTag()
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (vm.loggedIn) {
                        vm.me?.signature?.ifBlank { "点这里查看个人主页" } ?: "点这里查看个人主页"
                    } else {
                        "点这里登录，同步歌单与收藏"
                    },
                    color = s.text3,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text("›", color = s.text3, fontSize = 22.sp)
        }
        Spacer(Modifier.height(12.dp))

        MineGroup {
            MineRow(Icons.HeartFilled, "我喜欢的音乐", { vm.go(Route.Liked) }, vm.likedSongs.size.takeIf { it > 0 }?.toString())
            MineDivider()
            MineRow(Icons.History, "最近播放", { vm.go(Route.Recent) }, vm.recent.size.takeIf { it > 0 }?.toString())
            MineDivider()
            MineRow(Icons.Download, "已下载音乐", { vm.go(Route.Downloads) }, vm.localCount.takeIf { it > 0 }?.toString())
            MineDivider()
            MineRow(Icons.Download, "正在下载", { vm.go(Route.Downloading) }, vm.downloading.takeIf { it > 0 }?.toString())
            MineDivider()
            MineRow(Icons.Download, "音乐云盘", { vm.go(Route.Cloud) })
            MineDivider()
            MineRow(Icons.Queue, "播放队列", { vm.go(Route.Queue) })
        }
        Spacer(Modifier.height(12.dp))
        MineGroup {
            MineRow(Icons.Gear, "设置", { vm.go(Route.Settings) })
        }
    }
}

@Composable
private fun MineGroup(content: @Composable () -> Unit) {
    val s = skin
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(s.bg2),
    ) { content() }
}

@Composable
private fun MineDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 50.dp)
            .height(0.5.dp)
            .background(skin.line),
    )
}

@Composable
private fun MineRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    trailing: String? = null,
) {
    val s = skin
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (pressed) s.bgHover else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = s.accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, color = s.text0, fontSize = 16.sp, modifier = Modifier.weight(1f))
        if (!trailing.isNullOrBlank()) {
            Text(trailing, color = s.text3, fontSize = 13.sp)
            Spacer(Modifier.width(4.dp))
        }
        Text("›", color = s.text3, fontSize = 20.sp, lineHeight = 20.sp)
    }
}
