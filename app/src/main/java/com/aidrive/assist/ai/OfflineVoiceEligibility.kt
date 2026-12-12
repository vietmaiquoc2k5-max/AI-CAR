package com.aidrive.assist.ai

/** Voice metadata is a capability check; real network-disconnected synthesis is tested separately. */
object OfflineVoiceEligibility {
    fun accepts(language: String,country: String,networkRequired: Boolean,features: Set<String>): Boolean =
        language.equals("vi",true) && country.equals("VN",true) && !networkRequired &&
            "notInstalled" !in features && "networkTts" !in features
}
