package com.lpr.fieldconfig.data.net

import okhttp3.HttpUrl
import java.util.Locale

/** Refuse to send device credentials to anything but localhost or a private IPv4 address. */
internal fun rejectCredentialHost(url: HttpUrl): String? {
    val host = url.host.lowercase(Locale.ROOT)
    if (host == "localhost") return null
    val match = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(host)
        ?: return "拒绝向非私有地址发送设备凭据；请使用本地或私有 IPv4 地址"
    val octets = match.groupValues.drop(1).map { it.toInt() }
    if (octets.any { it !in 0..255 }) return "设备 IPv4 地址格式无效"
    val first = octets[0]
    val second = octets[1]
    val allowed = first == 10 || first == 127 ||
        (first == 172 && second in 16..31) ||
        (first == 192 && second == 168) ||
        (first == 169 && second == 254)
    return if (allowed) null else "拒绝向公网 IPv4 地址发送设备凭据；请使用本地或私有网络地址"
}
