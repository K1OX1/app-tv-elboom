package cl.elboomlicanray.tvlauncher

import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.view.KeyEvent
import cl.elboomlicanray.tvlauncher.data.helper.HotelPreferencesHelper
import cl.elboomlicanray.tvlauncher.data.helper.KioskPermissionHelper
import cl.elboomlicanray.tvlauncher.data.helper.TvInputSourceHelper
import cl.elboomlicanray.tvlauncher.data.repository.HotelTvRepository
import cl.elboomlicanray.tvlauncher.domain.model.GuestStayInfo
import cl.elboomlicanray.tvlauncher.domain.model.ScreenStayState
import cl.elboomlicanray.tvlauncher.domain.model.TvSessionMode
import cl.elboomlicanray.tvlauncher.presentation.modals.stay.CabinMediaPrefetcher
import cl.elboomlicanray.tvlauncher.presentation.playback.ExtractedYoutubeStream
import cl.elboomlicanray.tvlauncher.presentation.playback.NewPipeYoutubeExtractor
import cl.elboomlicanray.tvlauncher.service.KioskShellCommander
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

    @Test
    fun offlineCachedStaySanitizesExpiredGuestAfterCheckoutDateWhileKeepingWifi() {
        val expiredStay = GuestStayInfo(
            isOccupied = true,
            screenState = ScreenStayState.IN_STAY,
            title = "Bienvenido a Cabaña N°1",
            orderId = "852266818",
            guestFullName = "Huésped Anterior",
            guestFirstName = "Huésped",
            balance = 25000L,
            isPaid = false,
            checkinDate = "2026-12-10",
            checkoutDate = "2026-12-12",
            wifiNetwork = "elboomwifi",
            wifiPassword = "clave"
        )

        val cleaned = HotelTvRepository.sanitizeCachedStayIfPastCheckout(expiredStay, todayIso = "2026-12-14")
        assertFalse(cleaned.isOccupied)
        assertEquals(ScreenStayState.STANDBY, cleaned.screenState)
        assertEquals("", cleaned.guestFullName)
        assertEquals("", cleaned.orderId)
        assertEquals(0L, cleaned.balance)
        assertEquals("elboomwifi", cleaned.wifiNetwork)

        // Mismo día de checkout (2026-12-14) aún mantiene la estadía del huésped hasta confirmación del servidor
        val sameDay = HotelTvRepository.sanitizeCachedStayIfPastCheckout(expiredStay.copy(checkoutDate = "2026-12-14"), todayIso = "2026-12-14")
        assertTrue(sameDay.isOccupied)
        assertEquals("Huésped Anterior", sameDay.guestFullName)
    }

    @Test
    fun mergeAccessibilityServicesPreservesExistingAndDeduplicates() {
        assertEquals(
            KioskPermissionHelper.SERVICE_FLAT_COMPONENT,
            KioskPermissionHelper.mergeAccessibilityServices(null)
        )
        assertEquals(
            KioskPermissionHelper.SERVICE_FLAT_COMPONENT,
            KioskPermissionHelper.mergeAccessibilityServices("null : : ")
        )
        val combined = KioskPermissionHelper.mergeAccessibilityServices(
            "com.google.android.marvin.talkback/.TalkBackService:${KioskPermissionHelper.SERVICE_FLAT_COMPONENT}:com.google.android.marvin.talkback/.TalkBackService"
        )
        assertEquals(
            "com.google.android.marvin.talkback/.TalkBackService:${KioskPermissionHelper.SERVICE_FLAT_COMPONENT}",
            combined
        )
    }

    @Test
    fun resolveTvSessionModeBlocksStandaloneFromEverPairing() {
        assertEquals(
            TvSessionMode.STANDALONE_PUBLIC,
            HotelPreferencesHelper.resolveTvSessionMode(
                isUnitConfigured = true,
                hasValidCookie = true,
                isStandaloneMode = true
            )
        )
        assertEquals(
            TvSessionMode.PAIRED,
            HotelPreferencesHelper.resolveTvSessionMode(
                isUnitConfigured = true,
                hasValidCookie = true,
                isStandaloneMode = false
            )
        )
        assertEquals(
            TvSessionMode.UNPAIRED,
            HotelPreferencesHelper.resolveTvSessionMode(
                isUnitConfigured = false,
                hasValidCookie = true,
                isStandaloneMode = false
            )
        )
    }

    @Test
    fun zappingChannelStrategyMapsTclPageUpDownAndStandardChannelKeys() {
        assertEquals(
            KeyEvent.KEYCODE_CHANNEL_UP,
            KioskShellCommander.resolveChannelTargetKeyCode("HARDWARE_CHANNEL", isUp = true)
        )
        assertEquals(
            KeyEvent.KEYCODE_CHANNEL_DOWN,
            KioskShellCommander.resolveChannelTargetKeyCode("HARDWARE_CHANNEL", isUp = false)
        )
        assertEquals(
            KeyEvent.KEYCODE_PAGE_UP,
            KioskShellCommander.resolveChannelTargetKeyCode("PAGE_UP_DOWN", isUp = true)
        )
        assertEquals(
            KeyEvent.KEYCODE_PAGE_DOWN,
            KioskShellCommander.resolveChannelTargetKeyCode("PAGE_UP_DOWN", isUp = false)
        )
        assertEquals(
            null,
            KioskShellCommander.resolveChannelTargetKeyCode("GESTURE_SWIPE", isUp = true)
        )
        assertEquals(
            null,
            KioskShellCommander.resolveChannelTargetKeyCode("PASSTHROUGH_DPAD", isUp = false)
        )
    }
}
