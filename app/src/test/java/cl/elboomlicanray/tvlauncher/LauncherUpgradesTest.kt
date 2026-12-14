package cl.elboomlicanray.tvlauncher

import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper
import cl.elboomlicanray.tvlauncher.presentation.modals.stay.CabinMediaPrefetcher
import cl.elboomlicanray.tvlauncher.presentation.playback.ExtractedYoutubeStream
import cl.elboomlicanray.tvlauncher.presentation.playback.NewPipeYoutubeExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.AudioTrackType

class LauncherUpgradesTest {

    @Test
    fun audioPreferenceSelectsSpanishOrOriginalOverHigherBitrateEnglishDub() {
        val englishDub = NewPipeYoutubeExtractor.computeAudioPreferenceScore(
            localeLanguage = "en",
            trackName = "English",
            trackType = AudioTrackType.DUBBED,
            isM4aContainer = true,
            averageBitrate = 256
        )
        val spanishOriginal = NewPipeYoutubeExtractor.computeAudioPreferenceScore(
            localeLanguage = "es",
            trackName = "Español (original)",
            trackType = AudioTrackType.ORIGINAL,
            isM4aContainer = true,
            averageBitrate = 128
        )
        val englishOriginal = NewPipeYoutubeExtractor.computeAudioPreferenceScore(
            localeLanguage = "en",
            trackName = "English original",
            trackType = AudioTrackType.ORIGINAL,
            isM4aContainer = true,
            averageBitrate = 128
        )
        val spanishDub = NewPipeYoutubeExtractor.computeAudioPreferenceScore(
            localeLanguage = "es",
            trackName = "Español (Latinoamérica)",
            trackType = AudioTrackType.DUBBED,
            isM4aContainer = true,
            averageBitrate = 128
        )

        assertTrue(spanishOriginal > englishOriginal)
        assertTrue(englishOriginal > englishDub)
        assertTrue(spanishDub > englishDub)
    }

    @Test
    fun streamCandidateSerializationRoundTripMatches() {
        val original = listOf(
            ExtractedYoutubeStream(
                videoUrl = "https://example.com/v1080.mp4",
                audioUrl = "https://example.com/aes.m4a",
                isHls = false,
                label = "1080p HD"
            ),
            ExtractedYoutubeStream(
                videoUrl = "https://example.com/master.m3u8",
                audioUrl = null,
                isHls = true,
                label = "HLS HD"
            )
        )
        val encoded = NewPipeYoutubeExtractor.serializeCandidates(original)
        val decoded = NewPipeYoutubeExtractor.deserializeCandidates(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun cabinMediaPrefetcherCapsFullHdAndFiltersMarketingCollages() {
        assertEquals(1920, CabinMediaPrefetcher.FULL_HD_WIDTH)
        assertEquals(1080, CabinMediaPrefetcher.FULL_HD_HEIGHT)

        val photos = CabinMediaPrefetcher.filterGalleryPhotos(
            listOf(
                "https://i.postimg.cc/KvkXjb86/1.jpg",
                "https://i.postimg.cc/mkPnP3B5/2.jpg",
                "https://i.postimg.cc/1Xbjwgzh/5.jpg",
                "https://i.postimg.cc/6pJPQGSC/6.jpg"
            )
        )
        assertEquals(
            listOf(
                "https://i.postimg.cc/1Xbjwgzh/5.jpg",
                "https://i.postimg.cc/6pJPQGSC/6.jpg"
            ),
            photos
        )
    }

    @Test
    fun hdmiFilterIncludesOnlyConnectedOrStandbyExternalInputs() {
        assertTrue(
            TvInputSourceHelper.shouldIncludeInput(
                isPassthrough = true,
                type = TvInputInfo.TYPE_HDMI,
                inputState = TvInputManager.INPUT_STATE_CONNECTED
            )
        )
        assertTrue(
            TvInputSourceHelper.shouldIncludeInput(
                isPassthrough = true,
                type = TvInputInfo.TYPE_HDMI,
                inputState = TvInputManager.INPUT_STATE_CONNECTED_STANDBY
            )
        )
        assertFalse(
            TvInputSourceHelper.shouldIncludeInput(
                isPassthrough = true,
                type = TvInputInfo.TYPE_HDMI,
                inputState = TvInputManager.INPUT_STATE_DISCONNECTED
            )
        )
        assertFalse(
            TvInputSourceHelper.shouldIncludeInput(
                isPassthrough = false,
                type = TvInputInfo.TYPE_TUNER,
                inputState = TvInputManager.INPUT_STATE_CONNECTED
            )
        )
    }
}
