package com.aidrive.assist.ai

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory

/** Optional, reproducible crop-only evaluation. Supply TRAFFIC_LIGHT_EVAL_ZIP to run it. */
class TrafficLightDatasetEvaluationTest {
    @Test
    fun evaluatesS2tldGroundTruthCropsWhenArchiveIsProvided() {
        val archivePath = System.getProperty("traffic.light.eval.zip") ?: System.getenv("TRAFFIC_LIGHT_EVAL_ZIP")
        assumeTrue("Set -PtrafficLightEvalZip or TRAFFIC_LIGHT_EVAL_ZIP to the downloaded S2TLD archive", !archivePath.isNullOrBlank())
        val archive = File(checkNotNull(archivePath))
        assertTrue("S2TLD archive does not exist: $archive", archive.isFile)

        val states = listOf(TrafficLightState.RED, TrafficLightState.YELLOW, TrafficLightState.GREEN, TrafficLightState.UNKNOWN)
        val confusion = Array(states.size) { IntArray(states.size) }
        val rows = StringBuilder("frame,ground_truth,prediction,quality\n")
        val classifier = TrafficLightClassifier()
        val oneFrameGate = TrafficLightDecisionFilter(TrafficLightFilterConfig(stableFrames = 1))
        var evaluated = 0

        // The author-hosted ZIP uses GBK names for the outer Chinese-named folder.
        ZipFile(archive, Charset.forName("GBK")).use { zip ->
            val xmlEntries = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.endsWith(".xml", ignoreCase = true) }
                .sortedBy { it.name }
                .toList()
            require(xmlEntries.isNotEmpty()) { "No XML ground truth found in $archive" }

            xmlEntries.forEach { annotation ->
                val document = zip.getInputStream(annotation).use { secureDocumentBuilder().parse(it) }
                val root = document.documentElement
                val imageName = root.getElementsByTagName("filename").item(0)?.textContent?.trim()
                    ?: annotation.name.substringAfterLast('/').removeSuffix(".xml") + ".jpg"
                val imageEntry = zip.getEntry(annotation.name.replace("/Annotations/", "/JPEGImages/").removeSuffix(".xml") + ".jpg")
                    ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/JPEGImages/$imageName", ignoreCase = true) }
                    ?: error("No image paired with ${annotation.name}: $imageName")
                val image = zip.getInputStream(imageEntry).use { ImageIO.read(it) }
                    ?: error("Could not decode ${imageEntry.name}")
                val objects = root.getElementsByTagName("object")
                for (index in 0 until objects.length) {
                    val node = objects.item(index) as? Element ?: continue
                    val expected = groundTruthState(node.getElementsByTagName("name").item(0)?.textContent.orEmpty()) ?: continue
                    val bounds = node.getElementsByTagName("bndbox").item(0) as? Element ?: continue
                    val left = (bounds.textOf("xmin") - 1).coerceIn(0, image.width - 1)
                    val top = (bounds.textOf("ymin") - 1).coerceIn(0, image.height - 1)
                    val right = bounds.textOf("xmax").coerceIn(left + 1, image.width)
                    val bottom = bounds.textOf("ymax").coerceIn(top + 1, image.height)
                    val width = right - left
                    val height = bottom - top
                    val pixels = image.getRGB(left, top, width, height, null, 0, width)
                    val evidence = classifier.classify(TrafficLightRgbCrop(width, height, pixels))
                    val predicted = oneFrameGate.update(evidence)
                    oneFrameGate.reset()
                    val row = states.indexOf(expected)
                    val column = states.indexOf(predicted)
                    confusion[row][column]++
                    rows.append(imageName).append(',').append(expected.name).append(',').append(predicted.name)
                        .append(',').append(String.format(Locale.US, "%.3f", evidence.quality)).append('\n')
                    evaluated++
                }
                image.flush()
            }
        }

        require(evaluated > 0) { "No supported S2TLD labels found" }
        val report = buildString {
            appendLine("S2TLD high-resolution frame/crop evaluation")
            appendLine("dataset_zip_sha256=${sha256(archive)}")
            appendLine("evaluation=ground-truth crops; YOLO26n detection is excluded")
            appendLine("instances=$evaluated")
            appendLine("states=${states.joinToString(",") { it.name }}")
            appendLine("confusion_rows=ground_truth;columns=prediction")
            appendLine("confusion_header=state,${states.joinToString(",") { it.name }}")
            states.forEachIndexed { index, state -> appendLine("${state.name},${confusion[index].joinToString(",")}") }
            appendLine("per_state=state,support,precision,recall")
            states.forEachIndexed { index, state ->
                val support = confusion[index].sum()
                val predicted = confusion.sumOf { it[index] }
                val precision = if (predicted == 0) 0.0 else confusion[index][index].toDouble() / predicted
                val recall = if (support == 0) 0.0 else confusion[index][index].toDouble() / support
                appendLine("${state.name},$support,${String.format(Locale.US, "%.4f", precision)},${String.format(Locale.US, "%.4f", recall)}")
            }
        }
        val outputPath = System.getProperty("traffic.light.output.dir")
            ?: "experiments/traffic-lights-6.4/output"
        val output = File(outputPath)
        output.mkdirs()
        File(output, "s2tld-hsv-report.txt").writeText(report)
        File(output, "s2tld-hsv-predictions.csv").writeText(rows.toString())
        println(report)
    }

    private fun secureDocumentBuilder() = DocumentBuilderFactory.newInstance().apply {
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeature("http://xml.org/sax/features/external-general-entities", false)
        setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        isExpandEntityReferences = false
    }.newDocumentBuilder()

    private fun Element.textOf(name: String): Int =
        getElementsByTagName(name).item(0)?.textContent?.trim()?.toInt() ?: error("Missing $name")

    private fun groundTruthState(label: String): TrafficLightState? = when (label.trim().lowercase(Locale.ROOT)) {
        "red" -> TrafficLightState.RED
        "yellow" -> TrafficLightState.YELLOW
        "green" -> TrafficLightState.GREEN
        "off", "wait on", "wait_on", "wait-on" -> TrafficLightState.UNKNOWN
        else -> null
    }

    private fun sha256(file: File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
