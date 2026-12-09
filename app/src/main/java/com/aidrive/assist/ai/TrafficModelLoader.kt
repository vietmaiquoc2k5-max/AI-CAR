package com.aidrive.assist.ai

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest

data class TrafficModelArtifact(
    val assetName: String,
    val format: String,
    val sha256: String,
    val sourceUrl: String,
    val modelLicense: String,
    val datasetUrl: String,
    val datasetLicense: String,
    val inputName: String,
    val inputType: String,
    val inputShape: List<Long>,
    val inputLayout: String,
    val colorOrder: String,
    val normalization: String,
    val outputName: String,
    val outputType: String,
    val outputShape: List<Long>,
    val decoder: String,
    val classMap: Map<String, Int>,
)

private val MODEL_ASSET_NAME_PATTERN = Regex("[A-Za-z0-9_.-]+")
private val MODEL_SHA256_PATTERN = Regex("[A-Fa-f0-9]{64}")

internal fun TrafficModelArtifact.validationErrors(role: String, requiredClasses: Set<String>): List<String> = buildList {
    if (!MODEL_ASSET_NAME_PATTERN.matches(assetName) || assetName == "." || assetName == "..") {
        add("Invalid $role model asset name")
    }
    if (format !in setOf("TFLITE", "ONNX")) add("Unsupported $role model format: $format")
    if (!MODEL_SHA256_PATTERN.matches(sha256)) add("Invalid $role model SHA-256")
    if (!sourceUrl.startsWith("https://") || modelLicense.isBlank()) add("$role model provenance or license is missing")
    if (!datasetUrl.startsWith("https://") || datasetLicense.isBlank()) add("$role dataset provenance or license is missing")
    if (inputName.isBlank() || inputType.isBlank() || inputShape.size < 4 || inputShape.any { it == 0L || it < -1L }) {
        add("Invalid $role model input tensor contract")
    }
    if (inputLayout !in setOf("NCHW", "NHWC") || colorOrder !in setOf("RGB", "BGR") || normalization.isBlank()) {
        add("Invalid $role model preprocessing contract")
    }
    if (outputName.isBlank() || outputType.isBlank() || outputShape.isEmpty() || outputShape.any { it == 0L || it < -1L } || decoder.isBlank()) {
        add("Invalid $role model output tensor contract")
    }
    if (!classMap.keys.containsAll(requiredClasses)) {
        add("$role model class map is missing ${requiredClasses - classMap.keys}")
    }
    if (classMap.values.any { it < 0 } || classMap.values.toSet().size != classMap.size) {
        add("Invalid $role model class IDs")
    }
}

data class TrafficModelBundle(
    val schemaVersion: Int,
    val signModel: TrafficModelArtifact,
    val lightModel: TrafficModelArtifact,
) {
    fun validationErrors(): List<String> = buildList {
        if (schemaVersion != TrafficModelLoader.SUPPORTED_SCHEMA_VERSION) {
            add("Unsupported manifest schema version: $schemaVersion")
        }
        addAll(signModel.validationErrors("sign", TrafficModelLoader.REQUIRED_SIGN_CLASSES))
        addAll(lightModel.validationErrors("light", TrafficModelLoader.REQUIRED_LIGHT_CLASSES))
    }
}

data class LoadedTrafficDetectors(
    val signDetector: TrafficSignDetector,
    val lightDetector: TrafficLightDetector,
)

/** The reviewed runtime adapter owns interpreter creation and tensor decoding for one model bundle. */
fun interface TrafficModelAdapterFactory {
    fun load(context: Context, bundle: TrafficModelBundle): LoadedTrafficDetectors
}

sealed interface TrafficModelLoadResult {
    data class Loaded(val detectors: LoadedTrafficDetectors) : TrafficModelLoadResult
    data class Unavailable(val message: String) : TrafficModelLoadResult
    data class Error(val message: String) : TrafficModelLoadResult
}

/** Loads only a local, explicitly described bundle; it never downloads or guesses class labels. */
class TrafficModelLoader(
    private val adapterFactory: TrafficModelAdapterFactory? = null,
    private val approvedManifestSha256: Set<String> = APPROVED_MANIFEST_SHA256,
) {
    fun load(context: Context): TrafficModelLoadResult {
        val assetNames = context.assets.list("").orEmpty().toSet()
        if (MANIFEST_ASSET !in assetNames) {
            return TrafficModelLoadResult.Unavailable("No verified traffic model bundle is packaged")
        }

        val manifestBytes = try {
            context.assets.open(MANIFEST_ASSET).use { it.readBytes() }
        } catch (error: Exception) {
            return TrafficModelLoadResult.Error("Could not read traffic model manifest: ${error.message ?: error.javaClass.simpleName}")
        }
        val bundle = try {
            parseManifest(JSONObject(String(manifestBytes, Charsets.UTF_8)))
        } catch (error: Exception) {
            return TrafficModelLoadResult.Error("Could not parse traffic model manifest: ${error.message ?: error.javaClass.simpleName}")
        }

        val validationErrors = bundle.validationErrors()
        if (validationErrors.isNotEmpty()) {
            return TrafficModelLoadResult.Error(validationErrors.joinToString("; "))
        }

        val manifestHash = sha256(manifestBytes)
        if (approvedManifestSha256.none { it.equals(manifestHash, ignoreCase = true) }) {
            return TrafficModelLoadResult.Unavailable("Traffic model manifest is not approved by this build")
        }

        val artifacts = listOf(bundle.signModel, bundle.lightModel)
        val missingAssets = artifacts.map { it.assetName }.filterNot(assetNames::contains)
        if (missingAssets.isNotEmpty()) {
            return TrafficModelLoadResult.Unavailable("Traffic model assets missing: ${missingAssets.joinToString()}")
        }

        for (artifact in artifacts) {
            val actualHash = try {
                context.assets.open(artifact.assetName).use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    val digest = MessageDigest.getInstance("SHA-256")
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                    digest.digest().toHex()
                }
            } catch (error: Exception) {
                return TrafficModelLoadResult.Error("Could not hash ${artifact.assetName}: ${error.message ?: error.javaClass.simpleName}")
            }
            if (!actualHash.equals(artifact.sha256, ignoreCase = true)) {
                return TrafficModelLoadResult.Error("SHA-256 mismatch for ${artifact.assetName}")
            }
        }

        val factory = adapterFactory
            ?: return TrafficModelLoadResult.Unavailable("Verified files found, but no reviewed Android inference adapter is registered")
        return try {
            val detectors = factory.load(context, bundle)
            if (detectors.signDetector.status.state != TrafficModelState.LOADED ||
                detectors.lightDetector.status.state != TrafficModelState.LOADED
            ) {
                detectors.signDetector.close()
                detectors.lightDetector.close()
                TrafficModelLoadResult.Error("Traffic adapter did not load both model modules")
            } else {
                TrafficModelLoadResult.Loaded(detectors)
            }
        } catch (error: Exception) {
            TrafficModelLoadResult.Error("Traffic adapter initialization failed: ${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun parseManifest(json: JSONObject): TrafficModelBundle = TrafficModelBundle(
        schemaVersion = json.getInt("schemaVersion"),
        signModel = json.getJSONObject("signModel").toArtifact(),
        lightModel = json.getJSONObject("lightModel").toArtifact(),
    )

    private fun JSONObject.toArtifact(): TrafficModelArtifact {
        val classesJson = getJSONObject("classMap")
        val classMap = buildMap {
            val keys = classesJson.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                put(key, classesJson.getInt(key))
            }
        }
        return TrafficModelArtifact(
            assetName = getString("assetName"),
            format = getString("format"),
            sha256 = getString("sha256"),
            sourceUrl = getString("sourceUrl"),
            modelLicense = getString("modelLicense"),
            datasetUrl = getString("datasetUrl"),
            datasetLicense = getString("datasetLicense"),
            inputName = getString("inputName"),
            inputType = getString("inputType"),
            inputShape = getJSONArray("inputShape").longValues(),
            inputLayout = getString("inputLayout"),
            colorOrder = getString("colorOrder"),
            normalization = getString("normalization"),
            outputName = getString("outputName"),
            outputType = getString("outputType"),
            outputShape = getJSONArray("outputShape").longValues(),
            decoder = getString("decoder"),
            classMap = classMap,
        )
    }

    private fun org.json.JSONArray.longValues(): List<Long> = (0 until length()).map { getLong(it) }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    companion object {
        const val MANIFEST_ASSET = "traffic_models.json"
        const val SUPPORTED_SCHEMA_VERSION = 1

        /** Intentionally empty until a source, license, labels, tensors, and weights are reviewed. */
        val APPROVED_MANIFEST_SHA256: Set<String> = emptySet()

        val REQUIRED_SIGN_CLASSES = setOf(
            "SPEED_LIMIT_40", "SPEED_LIMIT_50", "SPEED_LIMIT_60", "SPEED_LIMIT_80", "STOP", "NO_ENTRY",
        )
        val REQUIRED_LIGHT_CLASSES = setOf("TRAFFIC_LIGHT", "RED", "YELLOW", "GREEN")

    }
}
