package com.aidrive.assist.ai

import org.junit.Assert.*
import org.junit.Test

class OfflineVoiceEligibilityTest {
    @Test fun installedVietnameseVoiceDoesNotRequireNetwork() {
        assertTrue(OfflineVoiceEligibility.accepts("vi","VN",false,setOf("embeddedTts")))
    }
    @Test fun networkOrMissingDataAreAlwaysRejected() {
        assertFalse(OfflineVoiceEligibility.accepts("vi","VN",true,emptySet()))
        assertFalse(OfflineVoiceEligibility.accepts("vi","VN",false,setOf("notInstalled")))
        assertFalse(OfflineVoiceEligibility.accepts("vi","VN",false,setOf("networkTts","embeddedTts")))
    }
    @Test fun otherLanguagesAndUnverifiedRegionalFallbacksAreRejected() {
        assertFalse(OfflineVoiceEligibility.accepts("en","VN",false,emptySet()))
        assertFalse(OfflineVoiceEligibility.accepts("vi","",false,emptySet()))
        assertFalse(OfflineVoiceEligibility.accepts("vi","US",false,emptySet()))
    }
}
