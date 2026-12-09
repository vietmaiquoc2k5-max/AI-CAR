package com.aidrive.assist.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficModelLoaderContractTest {
    @Test
    fun completeManifestMustDeclareEveryRequestedSignAndSignalClass() {
        assertTrue(validBundle().validationErrors().isEmpty())
    }

    @Test
    fun missingSpeedOrYellowClassMakesBundleInvalid() {
        val bundle = validBundle().copy(
            signModel = validBundle().signModel.copy(
                classMap = validBundle().signModel.classMap - "SPEED_LIMIT_60",
            ),
            lightModel = validBundle().lightModel.copy(
                classMap = validBundle().lightModel.classMap - "YELLOW",
            ),
        )

        val errors = bundle.validationErrors().joinToString(" ")
        assertTrue(errors.contains("SPEED_LIMIT_60"))
        assertTrue(errors.contains("YELLOW"))
    }

    @Test
    fun provenanceTensorContractAndClassIdsAreValidated() {
        val brokenSign = validBundle().signModel.copy(
            sourceUrl = "",
            modelLicense = "",
            inputShape = listOf(1L, 3L, 0L, 640L),
            classMap = validBundle().signModel.classMap + ("STOP" to 1),
        )
        val errors = brokenSign.validationErrors("sign", TrafficModelLoader.REQUIRED_SIGN_CLASSES)

        assertTrue(errors.any { it.contains("provenance or license") })
        assertTrue(errors.any { it.contains("input tensor contract") })
        assertTrue(errors.any { it.contains("class IDs") })
        assertFalse(errors.isEmpty())
    }

    private fun validBundle(): TrafficModelBundle {
        val signClasses = TrafficModelLoader.REQUIRED_SIGN_CLASSES.withIndex().associate { it.value to it.index }
        val lightClasses = TrafficModelLoader.REQUIRED_LIGHT_CLASSES.withIndex().associate { it.value to it.index }
        return TrafficModelBundle(
            schemaVersion = TrafficModelLoader.SUPPORTED_SCHEMA_VERSION,
            signModel = artifact("signs.onnx", signClasses),
            lightModel = artifact("lights.tflite", lightClasses),
        )
    }

    private fun artifact(name: String, classes: Map<String, Int>) = TrafficModelArtifact(
        assetName = name,
        format = if (name.endsWith("onnx")) "ONNX" else "TFLITE",
        sha256 = "a".repeat(64),
        sourceUrl = "https://models.example.org/model",
        modelLicense = "Apache-2.0",
        datasetUrl = "https://datasets.example.org/data",
        datasetLicense = "CC-BY-4.0",
        inputName = "images",
        inputType = "FLOAT32",
        inputShape = listOf(1, 3, 640, 640),
        inputLayout = "NCHW",
        colorOrder = "RGB",
        normalization = "0..1",
        outputName = "output",
        outputType = "FLOAT32",
        outputShape = listOf(1, 10, 8400),
        decoder = "yolo",
        classMap = classes,
    )
}
