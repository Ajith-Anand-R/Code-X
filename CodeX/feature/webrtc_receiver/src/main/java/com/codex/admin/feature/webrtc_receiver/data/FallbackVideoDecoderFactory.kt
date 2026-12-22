package com.codex.admin.feature.webrtc_receiver.data

import org.webrtc.EglBase
import org.webrtc.HardwareVideoDecoderFactory
import org.webrtc.SoftwareVideoDecoderFactory
import org.webrtc.VideoCodecInfo
import org.webrtc.VideoDecoder
import org.webrtc.VideoDecoderFactory

/**
 * Decodes incoming H.264/VP8/VP9 video using hardware MediaCodec first and falling back
 * to WebRTC's software decoder when a codec or device lacks hardware decode support.
 */
internal class FallbackVideoDecoderFactory(
    eglContext: EglBase.Context,
) : VideoDecoderFactory {

    private val hardwareFactory = HardwareVideoDecoderFactory(eglContext)
    private val softwareFactory = SoftwareVideoDecoderFactory()

    override fun createDecoder(codecInfo: VideoCodecInfo): VideoDecoder? =
        hardwareFactory.createDecoder(codecInfo) ?: softwareFactory.createDecoder(codecInfo)

    override fun getSupportedCodecs(): Array<VideoCodecInfo> {
        val merged = LinkedHashMap<String, VideoCodecInfo>()
        hardwareFactory.supportedCodecs.forEach { codec ->
            merged[codecKey(codec)] = codec
        }
        softwareFactory.supportedCodecs.forEach { codec ->
            merged.putIfAbsent(codecKey(codec), codec)
        }
        return merged.values.toTypedArray()
    }

    private fun codecKey(codec: VideoCodecInfo): String =
        "${codec.name}:${codec.params["profile-level-id"].orEmpty()}"
}
