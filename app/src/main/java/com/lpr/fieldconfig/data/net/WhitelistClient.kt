package com.lpr.fieldconfig.data.net

import com.lpr.fieldconfig.data.Device
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whitelist transport shared by private BUS and firmware HTTP clients. */
interface WhitelistClient {
    suspend fun readAll(device: Device, credentials: VzCredentials): VzResult<List<CameraWhitelistRecord>>
    suspend fun replaceAll(
        device: Device,
        credentials: VzCredentials,
        records: List<CameraWhitelistRecord>,
    ): VzResult<Unit>
    suspend fun deletePlates(
        device: Device,
        credentials: VzCredentials,
        plates: List<String>,
    ): VzResult<Unit>
}

/**
 * Tries the firmware's own web API first, then the Windows-SDK-derived private BUS.
 *
 * Both transports verify writes by reading back the camera list, so a Confirmed result always
 * reflects the camera's own state. A transport failure is not silently presented as success.
 */
class FallbackWhitelistClient(
    private val primary: WhitelistClient = FirmwareHttpWhitelistClient(),
    private val secondary: WhitelistClient = VzPrivateWhitelistClient(),
) : WhitelistClient {
    override suspend fun readAll(device: Device, credentials: VzCredentials): VzResult<List<CameraWhitelistRecord>> =
        firstConfirmed(primary, secondary) { it.readAll(device, credentials) }

    override suspend fun replaceAll(
        device: Device,
        credentials: VzCredentials,
        records: List<CameraWhitelistRecord>,
    ): VzResult<Unit> = firstConfirmed(primary, secondary) { it.replaceAll(device, credentials, records) }

    override suspend fun deletePlates(
        device: Device,
        credentials: VzCredentials,
        plates: List<String>,
    ): VzResult<Unit> = firstConfirmed(primary, secondary) { it.deletePlates(device, credentials, plates) }

    private suspend fun <T> firstConfirmed(
        primary: WhitelistClient,
        secondary: WhitelistClient,
        operation: suspend (WhitelistClient) -> VzResult<T>,
    ): VzResult<T> = withContext(Dispatchers.IO) {
        val first = try {
            operation(primary)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            VzResult.Failed(failureText("网页白名单通道异常", error))
        }
        if (first is VzResult.Confirmed) return@withContext first
        val second = try {
            operation(secondary)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            VzResult.Failed(failureText("私有 BUS 白名单通道异常", error))
        }
        if (second is VzResult.Confirmed) return@withContext second
        val firstMessage = (first as? VzResult.Failed)?.message.orEmpty()
        val secondMessage = (second as? VzResult.Failed)?.message.orEmpty()
        // 私有 BUS 是最后真正试过的通道，把它的原因放在前面，网页通道的说明跟在后面，
        // 这样现场看到的第一句话就是最接近根因的那一句。
        val parts = listOf(
            secondMessage.takeIf { it.isNotBlank() }?.let { "私有 BUS 通道：$it" },
            firstMessage.takeIf { it.isNotBlank() }?.let { "网页通道：$it" },
        ).filterNotNull()
        VzResult.Failed(parts.joinToString("；"))
    }

    private fun failureText(prefix: String, error: Exception): String {
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        return "$prefix：$detail"
    }
}
