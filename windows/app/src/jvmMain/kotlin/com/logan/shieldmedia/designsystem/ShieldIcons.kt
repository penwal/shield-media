package com.logan.shieldmedia.designsystem

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.logan.shieldmedia.resources.Res
import com.logan.shieldmedia.resources.ic_audio_lines
import com.logan.shieldmedia.resources.ic_captions
import com.logan.shieldmedia.resources.ic_check
import com.logan.shieldmedia.resources.ic_clapperboard
import com.logan.shieldmedia.resources.ic_disc_3
import com.logan.shieldmedia.resources.ic_download
import com.logan.shieldmedia.resources.ic_users
import com.logan.shieldmedia.resources.ic_film
import com.logan.shieldmedia.resources.ic_heart
import com.logan.shieldmedia.resources.ic_house
import com.logan.shieldmedia.resources.ic_info
import com.logan.shieldmedia.resources.ic_list_video
import com.logan.shieldmedia.resources.ic_pause
import com.logan.shieldmedia.resources.ic_play
import com.logan.shieldmedia.resources.ic_radio
import com.logan.shieldmedia.resources.ic_rotate_ccw
import com.logan.shieldmedia.resources.ic_rotate_cw
import com.logan.shieldmedia.resources.ic_search
import com.logan.shieldmedia.resources.ic_settings
import com.logan.shieldmedia.resources.ic_sliders_horizontal
import com.logan.shieldmedia.resources.ic_sparkles
import com.logan.shieldmedia.resources.ic_star
import com.logan.shieldmedia.resources.ic_tv_minimal
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Thin single-weight line icons (Lucide, 1.6 stroke) used everywhere instead of Material's filled set. */
object ShieldIcons {
    val Home = Res.drawable.ic_house
    val Movies = Res.drawable.ic_clapperboard
    val Shows = Res.drawable.ic_tv_minimal
    val Live = Res.drawable.ic_radio
    val Vod = Res.drawable.ic_film
    val Search = Res.drawable.ic_search
    val Settings = Res.drawable.ic_settings
    val Play = Res.drawable.ic_play
    val Pause = Res.drawable.ic_pause
    val Back10 = Res.drawable.ic_rotate_ccw
    val Forward30 = Res.drawable.ic_rotate_cw
    val Audio = Res.drawable.ic_audio_lines
    val Subtitles = Res.drawable.ic_captions
    val Info = Res.drawable.ic_info
    val Tune = Res.drawable.ic_sliders_horizontal
    val Check = Res.drawable.ic_check
    val Star = Res.drawable.ic_star
    val Heart = Res.drawable.ic_heart
    val Channels = Res.drawable.ic_list_video
    val Disc = Res.drawable.ic_disc_3
    val Download = Res.drawable.ic_download
    val Together = Res.drawable.ic_users
    val Sparkles = Res.drawable.ic_sparkles
}

@Composable
fun ShieldIcon(
    icon: DrawableResource,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
) {
    Icon(painterResource(icon), contentDescription, modifier.size(size), tint = tint)
}
